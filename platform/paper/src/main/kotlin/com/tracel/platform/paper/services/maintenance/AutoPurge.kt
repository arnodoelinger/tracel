package com.tracel.platform.paper.services.maintenance

import com.tracel.engine.store.PurgeCategory
import com.tracel.engine.store.PurgeFilter
import com.tracel.engine.store.PurgeSpec
import com.tracel.platform.common.failure.failed
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.config.AutoPurgeSettings
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.common.failure.rescueAll
import com.tracel.platform.paper.util.units.MILLIS_PER_MINUTE
import com.tracel.platform.paper.util.units.shortSpan
import com.tracel.platform.paper.util.units.toMib
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*

private const val FIRST_RUN_DELAY_MILLIS = 5L * MILLIS_PER_MINUTE

/**
 * Every `interval`, deletes what is older than `keep-*` for each category, for as long as the plugin lives.
 */
internal fun startAutoPurge(plugin: TracelPlugin, services: TracelServices, settings: AutoPurgeSettings): Job? {
    if (!settings.enabled) return null
    val keep = settings.keep.mapNotNull { [category, millis] -> millis?.let { category to it } }
    if (keep.isEmpty()) {
        plugin.logger.warning("Automatic purge is on, but every keep-* is \"forever\". Nothing to do.")
        return null
    }
    plugin.logger.info("Automatic purge is on, every ${shortSpan(settings.intervalMillis)}.")
    return services.scope.launch {
        delay(FIRST_RUN_DELAY_MILLIS.milliseconds)
        while (isActive) {
            sweep(plugin, services, keep)
            delay(settings.intervalMillis.milliseconds)
        }
    }
}

private suspend fun sweep(plugin: TracelPlugin, services: TracelServices, keep: List<Pair<PurgeCategory, Long>>) {
    if (!services.purging.compareAndSet(false, true)) {
        plugin.logger.info("Automatic purge skipped. Another purge or an import is running.")
        return
    }
    try {
        rescueAll({ failure ->
            plugin.logger.failed("Automatic purge failed", failure)
        }) {
            services.purgeGate.awaitIdle { plugin.logger.info("Automatic purge is waiting for a rollback to finish.") }
            val _ = services.capturing.flushCapture()
            val now = System.currentTimeMillis()
            var records = 0L
            var bytes = 0L
            for ([category, millis] in keep) {
                val spec = PurgeSpec(setOf(category), PurgeFilter(now - millis), wholeWindowsOnly = true)
                val report = services.storage.store.purgeSome(spec) { slice -> services.purgeGate.slice(slice = slice) }
                records += report.matched
                bytes += report.bytes
            }
            services.lastPurgeMillis = System.currentTimeMillis()
            if (records > 0) plugin.logger.info("Automatic purge took $records records, %.1f MiB.".format(Locale.ROOT, bytes.toMib()))
        }
    } finally {
        services.purging.set(false)
    }
}
