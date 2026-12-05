package com.glasslauncher

import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared bounded thread pools with core-thread timeout enabled so GlassLauncher never holds
 * dozens of idle threads in RAM on 2 GB TV hardware.
 */
object GlassExecutors {
    private fun namedFactory(prefix: String, prio: Int): ThreadFactory {
        val seq = AtomicInteger(1)
        return ThreadFactory { r ->
            Thread(r, "$prefix-${seq.getAndIncrement()}").apply {
                isDaemon = true
                priority = prio
            }
        }
    }

    /** Shared network / icon / thumbnail / avatar I/O pool (scales 0..8 threads, auto-reclaims idle threads after 20s). */
    val io: ExecutorService = ThreadPoolExecutor(
        6, 8, 20L, TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        namedFactory("GlassIO", Thread.NORM_PRIORITY - 1),
    ).apply { allowCoreThreadTimeOut(true) }

    /** Shared light background disk/download pool (scales 0..3 threads, auto-reclaims idle threads after 20s). */
    val disk: ExecutorService = ThreadPoolExecutor(
        2, 3, 20L, TimeUnit.SECONDS,
        LinkedBlockingQueue(),
        namedFactory("GlassDisk", Thread.NORM_PRIORITY - 1),
    ).apply { allowCoreThreadTimeOut(true) }
}
