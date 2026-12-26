package com.tracel.platform.paper.services

import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.store.Counters
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.engine.store.admin.StoreReport
import com.tracel.engine.store.admin.StoreSettings
import com.tracel.engine.store.admin.StoreSync
import com.tracel.platform.common.config.DEFAULT_PASTE_URL
import com.tracel.platform.common.config.Settings
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.common.maintenance.AutoPurge
import com.tracel.platform.common.monitoring.DiskLevel
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.monitoring.WriteRate
import com.tracel.platform.common.util.units.BYTES_PER_GIB
import com.tracel.platform.common.util.units.BYTES_PER_MIB
import com.tracel.platform.common.util.units.MILLIS_PER_DAY
import com.tracel.platform.common.util.units.MILLIS_PER_MINUTE
import com.tracel.platform.paper.integration.worldedit.WorldEditSupport
import org.bstats.bukkit.Metrics
import org.bstats.charts.AdvancedPie
import org.bstats.charts.DrilldownPie
import org.bstats.charts.SimplePie
import org.bstats.charts.SingleLineChart
import org.bstats.json.JsonObjectBuilder
import org.bukkit.Bukkit
import org.bukkit.plugin.java.JavaPlugin
import java.util.*
import java.util.concurrent.atomic.AtomicLong

// https://bstats.org/plugin/bukkit/Tracel/34524
private const val PLUGIN_ID: Int = 34524

private const val STORE_FRESH_MILLIS = MILLIS_PER_MINUTE
private const val DAY = MILLIS_PER_DAY

/**
 * bStats` charts.
 *
 * How `Tracel` is set up, how big its history gets, and what goes wrong with it out there.
 */
internal class TracelMetrics(
    private val plugin: JavaPlugin,
    private val settings: Settings,
    private val autoPurge: AutoPurge,
    private val worldEdit: WorldEditSupport,
    private val store: StoreAdmin,
    private val counters: Counters,
    private val writeRate: WriteRate,
    private val entityCapture: EntityCaptureQueue,
    private val forwardCompatible: Boolean,
) : Part {
    private var metrics: Metrics? = null

    private class StoreSample(private val store: StoreAdmin) {
        private var taken = 0L
        private var last: StoreReport? = null

        @Synchronized
        fun read(): StoreReport {
            val now = System.currentTimeMillis()
            last?.takeIf { now - taken < STORE_FRESH_MILLIS }?.let { return it }
            val fresh = store.report()
            taken = now
            last = fresh
            return fresh
        }
    }

    /**
     * Start Palantir.
     */
    override fun start() {
        JsonObjectBuilder().build()
        val metrics = Metrics(plugin, PLUGIN_ID)
        this.metrics = metrics
        setup(metrics)
        state(metrics)
        activity(metrics)
    }

    /**
     * Stop Palantir.
     */
    override suspend fun stop() {
        metrics?.shutdown()
        metrics = null
    }

    internal fun sizeBucket(bytes: Long): String = when {
        bytes < 100 * BYTES_PER_MIB -> "under 100 MiB"
        bytes < 500 * BYTES_PER_MIB -> "100-500 MiB"
        bytes < BYTES_PER_GIB -> "500 MiB-1 GiB"
        bytes < 5 * BYTES_PER_GIB -> "1-5 GiB"
        bytes < 10 * BYTES_PER_GIB -> "5-10 GiB"
        bytes < 25 * BYTES_PER_GIB -> "10-25 GiB"
        bytes < 50 * BYTES_PER_GIB -> "25-50 GiB"
        bytes < 100 * BYTES_PER_GIB -> "50-100 GiB"
        bytes < 250 * BYTES_PER_GIB -> "100-250 GiB"
        bytes < 500 * BYTES_PER_GIB -> "250-500 GiB"
        bytes < 1024 * BYTES_PER_GIB -> "500 GiB-1 TiB"
        else -> "1 TiB+"
    }

    internal fun sizeExact(bytes: Long): String = when {
        bytes < BYTES_PER_GIB -> "${bytes / BYTES_PER_MIB / 10 * 10} MiB"
        bytes < 10 * BYTES_PER_GIB -> "%.1f GiB".format(Locale.ROOT, bytes / (BYTES_PER_GIB / 10) / 10.0)
        bytes < 1024 * BYTES_PER_GIB -> "${bytes / BYTES_PER_GIB} GiB"
        else -> "%.1f TiB".format(Locale.ROOT, bytes / (BYTES_PER_GIB * 1024 / 10) / 10.0)
    }

    internal fun rowsBucket(rows: Long): String = when {
        rows < 1_000_000 -> "under 1M"
        rows < 10_000_000 -> "1M-10M"
        rows < 100_000_000 -> "10M-100M"
        rows < 500_000_000 -> "100M-500M"
        rows < 1_000_000_000 -> "500M-1B"
        rows < 5_000_000_000 -> "1B-5B"
        else -> "5B+"
    }

    internal fun rowsExact(rows: Long): String = when {
        rows < 1_000_000 -> "${rows / 100_000 * 100}k"
        rows < 10_000_000 -> "%.1fM".format(Locale.ROOT, rows / 500_000 * 0.5)
        rows < 1_000_000_000 -> "${rows / 10_000_000 * 10}M"
        else -> "%.1fB".format(Locale.ROOT, rows / 100_000_000 / 10.0)
    }

    internal fun lostBucket(lost: Long): String = when {
        lost < 2 -> "1"
        lost < 10 -> "2-9"
        lost < 100 -> "10-99"
        lost < 1_000 -> "100-999"
        lost < 10_000 -> "1k-10k"
        else -> "10k+"
    }

    internal fun perRowBucket(bytes: Long): String = when {
        bytes < 100 -> "under 100 B"
        bytes < 200 -> "100-199 B"
        bytes < 300 -> "200-299 B"
        bytes < 500 -> "300-499 B"
        else -> "500 B+"
    }

    internal fun ageBucket(millis: Long): String = when {
        millis < 7 * DAY -> "under 7d"
        millis < 30 * DAY -> "7-30d"
        millis < 90 * DAY -> "30-90d"
        millis < 365 * DAY -> "90d-1y"
        else -> "1y+"
    }

    internal fun keepBucket(millis: Long): String = when {
        millis <= 7 * DAY -> "keeps 7d"
        millis <= 30 * DAY -> "keeps 30d"
        millis <= 90 * DAY -> "keeps 90d"
        millis <= 365 * DAY -> "keeps 1y"
        else -> "keeps longer"
    }

    internal fun rateBucket(perSecond: Double): String = when {
        perSecond < 10 -> "under 10/s"
        perSecond < 100 -> "10-100/s"
        perSecond < 1_000 -> "100-1k/s"
        perSecond < 10_000 -> "1k-10k/s"
        else -> "10k+/s"
    }

    internal fun fillBucket(percent: Long): String = when {
        percent < 1 -> "under 1%"
        percent < 10 -> "1-10%"
        percent < 50 -> "10-50%"
        percent < 90 -> "50-90%"
        percent < 100 -> "90-100%"
        else -> "overflowed"
    }

    private fun setup(metrics: Metrics) {
        metrics.pie("sync_policy") {
            when (settings.store.sync) {
                StoreSync.EveryBatch -> "every-batch"
                is StoreSync.Interval -> "interval"
                StoreSync.Never -> "never"
            }
        }
        metrics.pie("advanced_tuning") {
            val defaults = StoreSettings()
            val untouched = settings.store.memtableBytes == defaults.memtableBytes &&
                    settings.store.maxFrozenMemtables == defaults.maxFrozenMemtables &&
                    settings.store.ringSlots == StoreSettings.DEFAULT_RING_SLOTS
            if (untouched) "defaults" else "tuned"
        }
        metrics.shares("logging_off") {
            val logging = settings.logging
            val off = buildList {
                if (!logging.blocks) add("blocks")
                if (!logging.items) add("items")
                if (!logging.entities) add("entities")
                if (!logging.events) add("events")
                if (!logging.worldEdit) add("worldedit")
                if (!logging.entityDamage) add("entity-damage")
            }
            off.ifEmpty { listOf("nothing") }.associateWith { 1 }
        }
        metrics.pie("auto_purge") {
            val purge = autoPurge.settings
            if (!purge.enabled) return@pie "off"
            purge.keep.values.filterNotNull().minOrNull()?.let(::keepBucket) ?: "keeps forever"
        }
        metrics.pie("max_radius") { settings.rollbackMaxRadius?.let(Telemetry::radiusBucket) ?: "unlimited" }
        metrics.pie("paste_host") { if (settings.paste.url == DEFAULT_PASTE_URL) "default" else "custom" }
        metrics.pie("world_edit") {
            val fawe = Bukkit.getPluginManager().isPluginEnabled(WorldEditSupport.FAWE)
            val any = fawe || Bukkit.getPluginManager().isPluginEnabled("WorldEdit")
            when {
                !any -> "none"
                !worldEdit.attached -> "not logged"
                fawe -> "fawe"
                else -> "worldedit"
            }
        }
        metrics.pie("server_support") { if (forwardCompatible) "newer than tested" else "tested" }
    }

    private fun state(metrics: Metrics) {
        val database = plugin.dataFolder.resolve("database")
        val sample = StoreSample(store)
        metrics.drill("database_size") {
            val bytes = sample.read().liveBytes
            mapOf(sizeBucket(bytes) to mapOf(sizeExact(bytes) to 1))
        }
        metrics.drill("history_rows") {
            val rows = sample.read().rows
            mapOf(rowsBucket(rows) to mapOf(rowsExact(rows) to 1))
        }
        metrics.pie("bytes_per_row") {
            val now = sample.read()
            if (now.rows < 100_000) null else perRowBucket(now.liveBytes / now.rows)
        }
        metrics.pie("history_age") {
            sample.read().oldestMillis?.let { ageBucket(System.currentTimeMillis() - it) } ?: "empty"
        }
        metrics.pie("disk_level") {
            DiskLevel.of(database.usableSpace, database.totalSpace).name.lowercase()
        }
        metrics.pie("write_rate") { writeRate.perSecond()?.let(::rateBucket) }
        metrics.pie("capture_ring_peak") {
            fillBucket(Telemetry.drainPeakBacklog() * 100 / settings.store.ringSlots.coerceAtLeast(1))
        }
        metrics.drill("capture_losses") {
            val ring = store.capture
            val entities = entityCapture.dropped
            val lost = buildMap {
                if (ring.dropped > 0) put("capture queue", mapOf(lostBucket(ring.dropped) to 1))
                if (entities > 0) put("entity queue", mapOf(lostBucket(entities) to 1))
            }
            lost.ifEmpty {
                mapOf((if (ring.ringFull > 0) "queue filled, nothing lost" else "none") to mapOf("none lost" to 1))
            }
        }
        metrics.line("events_logged", since { counters.seqIssued })
        metrics.line("events_lost", since { store.capture.dropped + entityCapture.dropped })
        metrics.shares("player_languages") {
            Bukkit.getOnlinePlayers().groupingBy { it.locale().language.ifEmpty { "unknown" } }.eachCount()
        }
    }

    private fun activity(metrics: Metrics) {
        val counted = listOf(
            Telemetry.COMMANDS, Telemetry.LOOKUP_FLAGS, Telemetry.ROLLBACK_FLAGS, Telemetry.ROLLBACK_RADIUS,
            Telemetry.ROLLBACK_WINDOW, Telemetry.ROLLBACK_OUTCOMES, Telemetry.ROLLBACK_SIZES, Telemetry.ROLLBACK_SPEED, Telemetry.UNDO_OUTCOMES, Telemetry.ERRORS, Telemetry.WARNINGS,
        )
        for (chart in counted) metrics.shares(chart) { Telemetry.drain(chart) }
        metrics.drill(Telemetry.ROLLBACK_PARTIAL) { Telemetry.drainInside(Telemetry.ROLLBACK_PARTIAL) }
        metrics.drill(Telemetry.ROLLBACK_TIME) { Telemetry.drainInside(Telemetry.ROLLBACK_TIME) }
        metrics.line("rollbacks_done") { Telemetry.drainRollbacksDone().coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
    }

    private fun Metrics.pie(id: String, read: () -> String?) =
        addCustomChart(SimplePie(id) { runCatching(read).getOrNull() })

    private fun Metrics.shares(id: String, read: () -> Map<String, Int>) =
        addCustomChart(AdvancedPie(id) { runCatching(read).getOrDefault(emptyMap()) })

    private fun Metrics.drill(id: String, read: () -> Map<String, Map<String, Int>>) =
        addCustomChart(DrilldownPie(id) { runCatching(read).getOrDefault(emptyMap()) })

    private fun Metrics.line(id: String, read: () -> Int) =
        addCustomChart(SingleLineChart(id) { runCatching(read).getOrDefault(0) })

    private fun since(total: () -> Long): () -> Int {
        val last = AtomicLong(total())
        return {
            val now = total()
            (now - last.getAndSet(now)).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
        }
    }
}
