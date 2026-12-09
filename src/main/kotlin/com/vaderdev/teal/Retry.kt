package com.vaderdev.teal

import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException

/**
 * Repeats an asynchronous attempt while its failures are retryable, [pauseMillis] apart, starting none later than
 * [windowMillis] after the first. A window of 0 makes one attempt; null retries until cancelled. [schedule] runs a
 * task after a delay and returns what cancels it.
 */
class Retry(
    private val windowMillis: Long?,
    private val pauseMillis: Long,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val schedule: (delayMillis: Long, task: () -> Unit) -> () -> Unit = ::scheduleOnPool,
) {
    /**
     * Completes like the first successful [attempt], or the first failure [retryable] refuses, or the last one.
     * [onRetry] hears each failure that gets another attempt. Cancelling the result stops the attempts.
     */
    fun <T> run(
        retryable: (Throwable) -> Boolean,
        onRetry: (Throwable) -> Unit = {},
        attempt: () -> CompletableFuture<T>,
    ): CompletableFuture<T> {
        val result = CompletableFuture<T>()
        val deadline = windowMillis?.let { clock() + it }

        fun next() {
            if (result.isDone) return
            val running = try {
                attempt()
            } catch (e: Exception) {
                CompletableFuture.failedFuture(e)
            }
            running.whenComplete { value, error ->
                val failure = (error as? CompletionException)?.cause ?: error
                when {
                    failure == null -> result.complete(value)
                    result.isDone -> Unit
                    retryable(failure) && (deadline == null || clock() + pauseMillis <= deadline) -> {
                        onRetry(failure)
                        val cancel = schedule(pauseMillis) { next() }
                        result.whenComplete { _, _ -> cancel() }
                    }
                    else -> result.completeExceptionally(failure)
                }
            }
        }

        next()
        return result
    }
}
