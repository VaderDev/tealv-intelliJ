package com.vaderdev.teal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

class RetryTest {

    private class Refused : RuntimeException("refused")
    private class Broken : RuntimeException("broken")

    private var now = 0L
    private val tasks = mutableListOf<Pair<Long, () -> Unit>>() // due time, task
    private val attempts = mutableListOf<Long>()
    private val retried = mutableListOf<Throwable>()

    private fun retry(windowMillis: Long?) = Retry(
        windowMillis = windowMillis,
        pauseMillis = 250,
        clock = { now },
        schedule = { delay, task ->
            val entry = now + delay to task
            tasks += entry
            ({ tasks.remove(entry) })
        },
    )

    private fun advanceTo(time: Long) {
        while (true) {
            val due = tasks.filter { it.first <= time }.minByOrNull { it.first } ?: break
            tasks.remove(due)
            now = due.first
            due.second()
        }
        now = time
    }

    /** Runs attempts that fail with [failures] in turn, then succeed with "attached". */
    private fun run(windowMillis: Long?, vararg failures: Throwable): CompletableFuture<String> {
        val pending = ArrayDeque(failures.toList())
        return retry(windowMillis).run(retryable = { it is Refused }, onRetry = { retried += it }) {
            attempts += now
            pending.removeFirstOrNull()?.let { CompletableFuture.failedFuture(it) } ?: CompletableFuture.completedFuture("attached")
        }
    }

    private fun failureOf(result: CompletableFuture<*>): Throwable =
        (runCatching { result.join() }.exceptionOrNull() as CompletionException).cause!!

    @Test
    fun `a retryable failure is retried after the pause until an attempt succeeds`() {
        val result = run(10_000, Refused(), Refused())
        advanceTo(10_000)

        assertEquals("attached", result.join())
        assertEquals(listOf(0L, 250L, 500L), attempts)
        assertEquals(2, retried.size)
    }

    @Test
    fun `no attempt starts after the window, the last failure is the result`() {
        val last = Refused()
        val result = run(600, Refused(), Refused(), last)
        advanceTo(10_000)

        assertEquals(listOf(0L, 250L, 500L), attempts)
        assertSame(last, failureOf(result))
    }

    @Test
    fun `a window of 0 makes one attempt`() {
        val result = run(0, Refused())

        assertEquals(listOf(0L), attempts)
        assertTrue(failureOf(result) is Refused)
        assertTrue(tasks.isEmpty())
    }

    @Test
    fun `without a window, attempts go on until one succeeds`() {
        val result = run(null, *Array(400) { Refused() })
        advanceTo(99_750)
        assertFalse(result.isDone)

        advanceTo(100_000)
        assertEquals("attached", result.join())
        assertEquals(401, attempts.size)
    }

    @Test
    fun `a failure that isn't retryable ends it at once`() {
        val result = run(10_000, Refused(), Broken())
        advanceTo(10_000)

        assertEquals(listOf(0L, 250L), attempts)
        assertTrue(failureOf(result) is Broken)
    }

    @Test
    fun `a failure wrapped by a future's stage counts as the failure itself`() {
        val pending = ArrayDeque(listOf(CompletionException(Refused())))
        val result = retry(10_000).run(retryable = { it is Refused }) {
            pending.removeFirstOrNull()?.let { CompletableFuture.failedFuture(it) } ?: CompletableFuture.completedFuture("attached")
        }
        advanceTo(10_000)

        assertEquals("attached", result.join())
    }

    @Test
    fun `cancelling the result stops further attempts`() {
        val result = run(10_000, Refused(), Refused(), Refused())
        result.cancel(false)
        advanceTo(10_000)

        assertEquals(listOf(0L), attempts)
        assertTrue(tasks.isEmpty())
        assertFalse(retried.isEmpty())
    }
}
