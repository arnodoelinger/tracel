package com.tracel.platform.common.maintenance

import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.store.admin.PurgeCategory
import com.tracel.engine.store.admin.PurgeFilter
import com.tracel.engine.store.admin.PurgeSpec
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.platform.common.config.AutoPurgeSettings
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.common.util.units.MILLIS_PER_MINUTE
import com.tracel.platform.common.util.units.shortSpan
import com.tracel.platform.common.util.units.toMib
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*

private const val FIRST_RUN_DELAY_MILLIS = 5L * MILLIS_PER_MINUTE

/**
 * Every `interval`, deletes what is older than `keep-*` for each category, for as long
 * as the plugin lives.
 */
public class AutoPurge(
    private val store: StoreAdmin,
    private val gate: PurgeGate,
    private val purging: AtomicBoolean,
    private val scope: CoroutineScope,
    private val logger: Logger,
    settings: AutoPurgeSettings,
    private val flushCapture: suspend () -> Boolean,
) : Part {
    @Volatile
    private var job: Job? = null

    @Volatile
    public var settings: AutoPurgeSettings = settings; private set

    @Volatile
    public var lastMillis: Long? = null; private set

    override fun start() {
        (val enabled, val intervalMillis, val keep1 = keep) = settings
        if (!enabled) return
        val keep = keep1.mapNotNull { [category, millis] -> millis?.let { category to it } }
        if (keep.isEmpty()) {
            logger.warning("Automatic purge is on, but every keep-* is \"forever\". Nothing to do.")
            return
        }
        logger.info("Automatic purge is on, every ${shortSpan(intervalMillis)}.")
        job = scope.launch {
            delay(FIRST_RUN_DELAY_MILLIS.milliseconds)
            while (isActive) {
                sweep(keep)
                delay(intervalMillis.milliseconds)
            }
        }
    }

    override suspend fun stop(): Unit = cancel()

    /**
     * Starts over with other settings.
     */
    public fun change(to: AutoPurgeSettings) {
        cancel()
        settings = to
        start()
    }

    private fun cancel() {
        job?.cancel()
        job = null
    }

    private suspend fun sweep(keep: List<Pair<PurgeCategory, Long>>) {
        if (!purging.compareAndSet(false, true)) {
            logger.info("Automatic purge skipped. Another purge or an import is running.")
            return
        }
        try {
            rescueAll({ failure -> logger.failed("Automatic purge failed", failure) }) {
                gate.awaitIdle { logger.info("Automatic purge is waiting for a rollback to finish.") }
                val _ = flushCapture()
                val now = System.currentTimeMillis()
                var records = 0L
                var bytes = 0L
                for ([category, millis] in keep) {
                    val spec = PurgeSpec(setOf(category), PurgeFilter(now - millis), wholeWindowsOnly = true)
                    val report = store.purgeSome(spec) { slice -> gate.slice(slice = slice) }
                    records += report.matched
                    bytes += report.bytes
                }
                lastMillis = System.currentTimeMillis()
                if (records > 0) logger.info("Automatic purge took $records records, %.1f MiB.".format(Locale.ROOT, bytes.toMib()))
            }
        } finally {
            purging.set(false)
        }
    }
}
