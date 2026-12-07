package com.vaderdev.teal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DebouncerTest {

    private var now = 0L
    private val tasks = mutableListOf<Pair<Long, () -> Unit>>() // due time, task
    private val runs = mutableListOf<Long>()
    private val debouncer = Debouncer(
        idleMillis = 500,
        maxWaitMillis = 5000,
        clock = { now },
        schedule = { delay, task ->
            val entry = now + delay to task
            tasks += entry
            ({ tasks.remove(entry) })
        },
        action = { runs += now },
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

    /** Events every [step] ms from now up to and including [until]. */
    private fun typeUntil(until: Long, step: Long = 100) {
        while (now <= until) {
            debouncer.event()
            if (now + step > until) break
            advanceTo(now + step)
        }
    }

    @Test
    fun `acts once events pause`() {
        typeUntil(1000)
        advanceTo(10_000)
        assertEquals(listOf(1500L), runs)
    }

    @Test
    fun `acts at least every max wait while events go on`() {
        typeUntil(12_000)
        advanceTo(20_000)
        assertEquals(listOf(5000L, 10_000L, 12_500L), runs)
    }

    @Test
    fun `a single event acts after the idle time`() {
        debouncer.event()
        advanceTo(499)
        assertEquals(emptyList<Long>(), runs)
        advanceTo(500)
        assertEquals(listOf(500L), runs)
    }

    @Test
    fun `a task cancelled too late stands down`() {
        val stale = mutableListOf<() -> Unit>()
        val late = Debouncer(500, 5000, clock = { now }, schedule = { _, task -> stale += task; {} }, action = { runs += now })
        late.event()
        late.event()
        stale.forEach { it() }
        assertEquals(1, runs.size, "only the latest schedule acts")
    }
}
