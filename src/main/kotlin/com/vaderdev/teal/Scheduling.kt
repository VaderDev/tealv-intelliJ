package com.vaderdev.teal

import com.intellij.util.concurrency.AppExecutorUtil
import java.util.concurrent.TimeUnit

/** Runs [task] on the IDE's scheduled pool after [delayMillis]; returns what cancels it. */
internal fun scheduleOnPool(delayMillis: Long, task: () -> Unit): () -> Unit {
    val future = AppExecutorUtil.getAppScheduledExecutorService().schedule(task, delayMillis, TimeUnit.MILLISECONDS)
    return { future.cancel(false) }
}
