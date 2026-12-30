package com.tracel.storage.chrono

import com.tracel.annotations.Locked
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.reason
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.chrono.capsule.CapsuleView
import com.tracel.storage.chrono.diagenesis.Diagenesis
import com.tracel.storage.chrono.diagenesis.DiagenesisSettings
import com.tracel.storage.chrono.diagenesis.DiagenesisStats
import com.tracel.storage.chrono.diagenesis.Hint
import com.tracel.storage.chrono.query.ChronoReader
import com.tracel.storage.chrono.query.SpotListings
import com.tracel.storage.codec.Tag
import com.tracel.storage.lsm.LsmOptions
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.lang.foreign.ValueLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.*
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

/**
 * How chrono files the world's history.
 */
data class ChronoSettings(
    val windowMillis: Long = LsmOptions.DAY_MILLIS,
    val passMillis: Long = 5_000L,
    val diagenesis: DiagenesisSettings = DiagenesisSettings(),
    val capsuleRows: Int = Chrono.CAPSULE_ROWS,
    val clock: () -> Long = System::currentTimeMillis,
)

/**
 * The world's history, kept by place: every block and entity change,
 * in capsules of one tile for one window.
 */
class Chrono private constructor(private val storage: TracelStorage, val settings: ChronoSettings) {
    private val logger = Logger.getLogger(Chrono::class.java.name)
    private val scope = CoroutineScope(
        SupervisorJob() + storage.dispatcher + CoroutineExceptionHandler { _, failure ->
            logger.failed("Chrono could not merge", failure)
        },
    )

    internal val mergeLock = Mutex()
    private val newest = LongArray(Lane.entries.size)

    internal val fragmentTiles = FragmentTiles()
    internal val listings = SpotListings()
    internal val diagenesis =
        Diagenesis(settings.diagenesis, settings.windowMillis, settings.capsuleRows, storage.interning, fragmentTiles)

    /**
     * The writer of [lane] for [unit]: one per unit, joined to its savepoints and its commit.
     */
    internal fun writer(unit: StorageUnit, lane: Lane): ChronoWriter =
        unit.participant(writerKeys[lane.id]) {
            ChronoWriter(
                lane, settings.windowMillis, { tile, l, bytes -> diagenesis.note(tile, l, bytes, settings.clock()) },
                fragmentTiles::staged, listings::added, { seq -> newest[lane.id] = maxOf(newest[lane.id], seq) },
            )
        }

    /**
     * A reader over what [unit]'s snapshot holds.
     */
    fun reader(unit: StorageUnit): ChronoReader = ChronoReader(capsules(unit))

    /**
     * Merges [tile]'s fragments on the next pass, however young:
     * nothing will change there for a while.
     */
    fun quiet(tile: Tile) {
        hint(Hint.Quiet(tile))
    }

    /**
     * Takes the game side's advice on how to settle history.
     *
     * It only ever changes when, never what.
     */
    fun hint(hint: Hint) {
        diagenesis.hint(hint, settings.clock())
    }

    /**
     * Runs [block] with the merger held off: a purge rewrites capsules,
     * and a merge in the middle would resurrect rows.
     */
    @Locked
    internal suspend fun <T> pausingMergesLocked(block: suspend () -> T): T = block()

    /**
     * Merges everything that waits, now.
     *
     * Shutdown, and tests that want capsules rather than fragments.
     */
    suspend fun mergeAll() {
        while (true) {
            val due = diagenesis.due(settings.clock(), all = true, limit = settings.diagenesis.tilesPerPass)
            if (due.isEmpty()) return
            silt(due)
        }
    }

    /**
     * Merges everything that waits, then presses every window up to and including the current one as
     * if it had closed.
     *
     * A developer's tool.
     */
    suspend fun settle() {
        mergeAll()
        val window = settings.windowMillis
        val closed = (Math.floorDiv(settings.clock(), window) + 1) * window
        while (diagenesis.sweeping(closed)) press(closed, pressAll = true)
        mergeAll()
    }

    /**
     * Reads the newest capsules of [tile] once,
     * so the blocks under them are in the cache before anyone asks.
     */
    suspend fun warm(tile: Tile) {
        storage.read {
            for (lane in Lane.entries) {
                scan(ChronoKeys.capsules(tile, lane)).use { cursor ->
                    var n = 0
                    while (n++ < WARM_CAPSULES && cursor.next()) lane.open(cursor.value()).cells
                }
            }
        }
    }

    /**
     * The wall clock of the first change at or after sequence [seq], or `null` with none:
     * where a history begins.
     *
     * Every capsule's time row says its first sequence and when; only one that straddles
     * [seq] is opened, and the oldest of the rest.
     */
    fun firstMillisFrom(unit: StorageUnit, seq: Long, lanes: List<Lane> = Lane.WORLD): Long? {
        var bestSeq = Long.MAX_VALUE
        var bestMillis: Long? = null
        fun offer(s: Long, m: Long) {
            if (s in seq..<bestSeq) {
                bestSeq = s
                bestMillis = m
            }
        }
        val whole = ArrayList<Begun>()
        unit.scan(Tag.CHRONO_TIME.prefix).use { cursor ->
            while (cursor.next()) {
                val last = Tag.CHRONO_TIME.long(cursor, 0)
                if (last < seq) break
                val v = ByteBuffer.wrap(cursor.value().toArray(ValueLayout.JAVA_BYTE)).order(ByteOrder.LITTLE_ENDIAN)
                val first = v.getLong(1)
                val tile = Tile.of(
                    Tag.CHRONO_TIME.int(cursor, 1),
                    Tag.CHRONO_TIME.int(cursor, 2),
                    Tag.CHRONO_TIME.int(cursor, 3)
                )
                val lane = Lane.of(Tag.CHRONO_TIME.u8(cursor, 4))
                if (lane !in lanes) continue
                val key = ChronoKeys.capsule(tile, lane, last)
                if (first >= seq) {
                    whole += Begun(first, v.getLong(9), key)
                    continue
                }
                val stored = unit.get(key) ?: continue
                val view = lane.open(stored)
                val seqs = view.seqs()
                val millis = view.millis()
                for (i in seqs.indices) if (seqs[i] >= seq) {
                    offer(seqs[i], millis[i]); break
                }
            }
        }
        whole.sortBy { it.seq }
        whole.firstOrNull { unit.get(it.key) != null }?.let { offer(it.seq, it.millis) }
        for (lane in lanes) {
            for ([_, view] in StoredCapsules(unit, fragmentTiles = fragmentTiles).allFragments(lane)) {
                if (view.lastSeq < seq) continue
                val seqs = view.seqs()
                val millis = view.millis()
                for (i in seqs.indices) if (seqs[i] >= seq) {
                    offer(seqs[i], millis[i]); break
                }
            }
        }
        return bestMillis
    }

    /**
     * Where chrono stands.
     */
    fun stats(): ChronoStats = diagenesis.stats().let { d ->
        ChronoStats(d.waitingFragments, d.runs, d.bytes, d)
    }

    /**
     * The capsules [unit]'s snapshot holds, as a reader or a walk lists them.
     */
    internal fun capsules(unit: StorageUnit): StoredCapsules = StoredCapsules(unit, diagenesis::read, fragmentTiles)

    /**
     * Whether [tile]'s history on [lane] already has sequence [seq].
     */
    internal fun holds(unit: StorageUnit, tile: Tile, lane: Lane, seq: Long): Boolean {
        if (seq > newest[lane.id]) return false
        var held = false
        StoredCapsules(unit, fragmentTiles = fragmentTiles).tile(tile, lane) { view ->
            when {
                seq > view.lastSeq -> false
                seq >= view.firstSeq && view.seqs().binarySearch(seq) >= 0 -> {
                    held = true
                    false
                }

                else -> true
            }
        }
        return held
    }

    /**
     * The capsules and fragments on [lane], anywhere, that hold any of [seqs].
     */
    internal fun holding(unit: StorageUnit, lane: Lane, seqs: LongArray): List<Pair<Tile, CapsuleView>> {
        if (seqs.isEmpty()) return emptyList()
        val lowest = seqs.min()
        val highest = seqs.max()
        val sorted = seqs.sortedArray()
        fun holdsAny(first: Long, last: Long): Boolean {
            val at = sorted.binarySearch(first).let { if (it < 0) -it - 1 else it }
            return at < sorted.size && sorted[at] <= last
        }

        val out = ArrayList<Pair<Tile, CapsuleView>>()
        unit.scan(Tag.CHRONO_TIME.prefix).use { cursor ->
            while (cursor.next()) {
                val last = Tag.CHRONO_TIME.long(cursor, 0)
                if (last < lowest) break
                if (Tag.CHRONO_TIME.u8(cursor, 4) != lane.id) continue
                val first =
                    ByteBuffer.wrap(cursor.value().toArray(ValueLayout.JAVA_BYTE)).order(ByteOrder.LITTLE_ENDIAN)
                        .getLong(1)
                if (first > highest || !holdsAny(first, last)) continue
                val tile = Tile.of(
                    Tag.CHRONO_TIME.int(cursor, 1),
                    Tag.CHRONO_TIME.int(cursor, 2),
                    Tag.CHRONO_TIME.int(cursor, 3)
                )
                out += tile to lane.open(unit.get(ChronoKeys.capsule(tile, lane, last)) ?: continue)
            }
        }
        for ([tile, view] in StoredCapsules(unit, fragmentTiles = fragmentTiles).allFragments(lane)) if (holdsAny(
                view.firstSeq,
                view.lastSeq
            )
        ) out += tile to view
        return out
    }

    /**
     * One pass at the settings' clock: the tiles worth merging are silted,
     * then a slice of the shelf is looked over for pressing.
     *
     * The background loop's step, and the simulations'.
     */
    internal suspend fun pass() {
        val now = settings.clock()
        val due = diagenesis.due(now, all = false, limit = settings.diagenesis.tilesPerPass)
        if (due.isNotEmpty()) silt(due)
        if (diagenesis.sweeping(now)) press(now)
    }

    private suspend fun silt(due: List<Pair<Tile, Lane>>) = mergeLock.withLock {
        for ([tile, lane] in due) storage.write { diagenesis.silt(this, tile, lane) }
    }

    private suspend fun press(now: Long, pressAll: Boolean = false) = mergeLock.withLock {
        val ripe = storage.write { diagenesis.sweep(this, now, pressAll) }
        for (tile in ripe) storage.write { diagenesis.press(this, tile, now, pressAll) }
    }

    private fun start() {
        StorageUnit.open(storage.engine).use {
            diagenesis.discover(it, settings.clock())
            fragmentTiles.learn(it)
            learnNewest(it)
        }
        storage.afterReplace {
            fragmentTiles.forget()
            listings.forget()
            StorageUnit.open(storage.engine).use {
                fragmentTiles.learn(it)
                learnNewest(it)
            }
        }
        scope.launch {
            while (isActive) {
                delay(settings.passMillis.milliseconds)
                try {
                    pass()
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: Exception) {
                    logger.log(Level.WARNING, "Chrono pass failed (${failure.reason()}); trying again.", failure)
                }
            }
        }
        storage.whenClosing { scope.cancel() }
    }

    private fun learnNewest(unit: StorageUnit) {
        newest.fill(Long.MIN_VALUE)
        unit.scan(Tag.CHRONO_TIME.prefix).use { cursor ->
            while (cursor.next()) {
                if (Lane.of(Tag.CHRONO_TIME.u8(cursor, 4)) in CLOCKED) continue
                newest.fill(Tag.CHRONO_TIME.long(cursor, 0))
                break
            }
        }
        unit.scan(Tag.CHRONO_FRAGMENT.prefix).use { cursor ->
            while (cursor.next()) {
                val lane = Tag.CHRONO_FRAGMENT.u8(cursor, 3)
                newest[lane] = maxOf(newest[lane], Tag.CHRONO_FRAGMENT.long(cursor, 4))
            }
        }
    }

    companion {
        private val CLOCKED = EnumSet.of(Lane.VISITS, Lane.MODES)
        private val writerKeys = Array(Lane.entries.size) { Any() }
        private val all = WeakHashMap<TracelStorage, Chrono>()

        private const val WARM_CAPSULES = 4

        const val CAPSULE_ROWS: Int = 16_384

        fun of(storage: TracelStorage, settings: ChronoSettings = ChronoSettings()): Chrono = synchronized(all) {
            all.getOrPut(storage) { Chrono(storage, settings).also { it.start() } }
        }
    }
}

/**
 * What chrono is doing: fragments waiting, merges done and the bytes they wrote,
 * since it started.
 */
data class ChronoStats(
    val waitingFragments: Int,
    val merges: Long,
    val mergedBytes: Long,
    val diagenesis: DiagenesisStats,
)

private class Begun(val seq: Long, val millis: Long, val key: ByteArray)
