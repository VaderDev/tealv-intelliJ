package com.vaderdev.teal

import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.TimeUnit

/**
 * Runs [action] once [event] calls pause for [idleMillis], and at least every [maxWaitMillis] while they
 * don't. Thread-safe. [schedule] runs a task after a delay and returns what cancels it.
 */
class Debouncer(
    private val idleMillis: Long,
    private val maxWaitMillis: Long,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val schedule: (delayMillis: Long, task: () -> Unit) -> () -> Unit = ::scheduleOnPool,
    private val action: () -> Unit,
) {
    /** When the first event not yet acted on came; null when none is pending. */
    private var pendingSince: Long? = null
    private var cancelPending: (() -> Unit)? = null

    /** Counts schedules, so a task that started before its cancellation stands down. */
    private var generation = 0

    @Synchronized
    fun event() {
        val now = clock()
        val since = pendingSince ?: now.also { pendingSince = it }
        cancelPending?.invoke()
        val delay = minOf(idleMillis, since + maxWaitMillis - now).coerceAtLeast(0)
        val scheduled = ++generation
        cancelPending = schedule(delay) { fire(scheduled) }
    }

    private fun fire(scheduled: Int) {
        synchronized(this) {
            if (scheduled != generation) return
            pendingSince = null
            cancelPending = null
        }
        action()
    }
}

private fun scheduleOnPool(delayMillis: Long, task: () -> Unit): () -> Unit {
    val future = AppExecutorUtil.getAppScheduledExecutorService().schedule(task, delayMillis, TimeUnit.MILLISECONDS)
    return { future.cancel(false) }
}
