package com.tracel.platform.common.capture.guard

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachCell
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packCell
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.util.concurrent.ThreadFlag
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock

private val EMPTY_CELLS = ShortArray(0)
private val EMPTY_STAMPS = IntArray(0)

private const val WRITTEN_TTL_TICKS = 20L
private const val WRITTEN_KEPT = 1 shl 20
private const val FULL_SWEEPS_PER_TTL = 10L
private const val SECTION_CELLS = 4096
private const val FREE: Short = -1
private const val SPARSE_START = 4
private const val SPARSE_MAX = 256
private const val STAMP_OFFSET = 1L shl 20

/**
 * A world guard that tracks when the plugin is restoring blocks and when blocks
 * were last written.
 *
 * This class is thread-safe.
 */
public class SelfManagedWorldGuard {
    private val active = ThreadFlag()
    private val written = WrittenPositions(WRITTEN_TTL_TICKS, WRITTEN_KEPT)

    @Volatile
    public var onWrote: ((List<StructureStep>) -> Unit)? = null

    @Volatile
    public var onWroteCells: ((world: WorldId, x: Int, y: Int, z: Int, cells: LongArray) -> Unit)? = null

    @Volatile
    public var onRestore: (() -> Unit)? = null

    public val isRestoring: Boolean get() = active.isSet

    /**
     * Sets the flag for the duration of [action], restoring it afterward.
     */
    public fun <T> whileRestoring(action: () -> T): T = active.during(action)

    /**
     * Sets the flag without a block, for a restore that spans ticks and must drop it between them.
     * Pair with [leave], passing back what this returned.
     */
    public fun enter(): Boolean {
        onRestore?.invoke()
        return active.enter()
    }

    /**
     * Restores the flag to what [enter] returned.
     */
    public fun leave(previous: Boolean) {
        active.leave(previous)
        onRestore?.invoke()
    }

    /**
     * Marks where [steps] are as written, so that listeners can ignore them.
     * The mark expires after a second of game time.
     *
     * This is used for the same reason as [isRestoring].
     */
    public fun wrote(steps: List<StructureStep>, tick: Long = GameClock.now()) {
        written.putAll(steps, tick)
        onWrote?.invoke(steps)
    }

    /**
     * [wrote] for [cells] of the chunk section at [x], [y], [z], a bit each.
     */
    public fun wrote(world: WorldId, x: Int, y: Int, z: Int, cells: LongArray, tick: Long = GameClock.now()) {
        written.put(world, x, y, z, cells, tick)
        onWroteCells?.invoke(world, x, y, z, cells)
    }

    public fun wroteSince(cell: BlockPos, readTick: Long): Boolean =
        written.wroteSince(cell, readTick)
}

private class WrittenPositions(
    private val ttl: Long,
    private val capacity: Int,
) {
    private val worlds = ConcurrentHashMap<UUID, ConcurrentHashMap<Long, WrittenSection>>()
    private val kept = AtomicInteger()
    private val sweptAt = AtomicLong(GameClock.now())
    private val fullSweptAt = AtomicLong(0L)

    fun putAll(steps: List<StructureStep>, timestamp: Long) {
        val now = GameClock.now()

        if (kept.get() >= capacity) sweepFull(now)

        var section: WrittenSection? = null
        steps.eachCell(
            open = { world, x, y, z ->
                section?.unlock(timestamp)
                section = lockedSection(world.uuid, packCell(x, y, z), timestamp)
            },
        ) { cell ->
            if (section!!.put(cell, timestamp, room = kept.get() < capacity)) kept.incrementAndGet()
        }
        section?.unlock(timestamp)

        sweep(now)
    }

    fun put(world: WorldId, x: Int, y: Int, z: Int, cells: LongArray, timestamp: Long) {
        val now = GameClock.now()
        if (kept.get() >= capacity) sweepFull(now)
        val section = lockedSection(world.uuid, packCell(x, y, z), timestamp)
        try {
            kept.addAndGet(section.put(cells, timestamp, room = kept.get() < capacity))
        } finally {
            section.unlock(timestamp)
        }
        sweep(now)
    }

    fun wroteSince(key: BlockPos, readTick: Long): Boolean {
        val section = worlds[key.world.uuid]?.get(sectionKey(key.x, key.y, key.z)) ?: return false
        val timestamp = section.at(cellIndex(key.x, key.y, key.z)) ?: return false

        if (GameClock.now() - timestamp > ttl) return false

        return timestamp >= readTick
    }

    private fun lockedSection(world: UUID, at: Long, timestamp: Long): WrittenSection {
        val byKey = worlds.computeIfAbsent(world) { ConcurrentHashMap() }
        while (true) {
            val section = byKey.computeIfAbsent(at) { WrittenSection(timestamp) }
            section.lock()
            if (byKey[at] === section) return section
            section.unlock(timestamp)
        }
    }

    private fun sweepFull(now: Long) {
        val previous = fullSweptAt.get()
        if (now - previous < ttl / FULL_SWEEPS_PER_TTL) return
        if (!fullSweptAt.compareAndSet(previous, now)) return

        sweep(now, force = true)
    }

    private fun sweep(now: Long, force: Boolean = false) {
        val previous = sweptAt.get()
        if (!force && now - previous < ttl) return
        if (!sweptAt.compareAndSet(previous, now)) return

        for (byKey in worlds.values) {
            byKey.values.removeIf { section ->
                val gone = section.expired(now, ttl)
                if (gone != null) kept.addAndGet(-gone)
                gone != null
            }
        }
    }
}

private class Mask(val cells: LongArray, val timestamp: Long) {
    operator fun contains(cell: Int): Boolean = cells[cell shr 6] ushr cell and 1L != 0L
}

private class WrittenSection(private val base: Long) {
    private val guard = ReentrantLock()
    private var newest = base
    private var size = 0
    private var cells = ShortArray(SPARSE_START) { FREE }
    private var stamps = IntArray(SPARSE_START)
    private var dense: IntArray? = null
    private val masks = ArrayList<Mask>(1)

    fun lock() = guard.lock()

    fun unlock(timestamp: Long) {
        if (timestamp > newest) newest = timestamp
        guard.unlock()
    }

    fun put(cell: Int, timestamp: Long, room: Boolean): Boolean {
        val stamp = (timestamp - base + STAMP_OFFSET).toInt()
        dense?.let { all ->
            val fresh = all[cell] == 0
            if (fresh && !room) return false
            all[cell] = stamp
            return fresh
        }
        var slot = slotOf(cell)
        while (cells[slot] != FREE) {
            if (cells[slot].toInt() == cell) {
                stamps[slot] = stamp
                return false
            }
            slot = (slot + 1) and (cells.size - 1)
        }
        if (!room) return false
        cells[slot] = cell.toShort()
        stamps[slot] = stamp
        if (++size * 2 > cells.size) grow()
        return true
    }

    fun put(cells: LongArray, timestamp: Long, room: Boolean): Int {
        if (!room) return 0
        masks += Mask(cells, timestamp)
        return cells.size
    }

    fun at(cell: Int): Long? {
        guard.lock()
        try {
            val stamp = dense?.get(cell) ?: sparseAt(cell)
            val single = if (stamp == 0) null else base + stamp - STAMP_OFFSET
            val whole = masks.lastOrNull { cell in it }?.timestamp ?: return single
            return if (single == null) whole else maxOf(single, whole)
        } finally {
            guard.unlock()
        }
    }

    fun expired(now: Long, ttl: Long): Int? {
        guard.lock()
        try {
            if (now - newest <= ttl) return null
            return (dense?.count { it != 0 } ?: size) + masks.sumOf { it.cells.size }
        } finally {
            guard.unlock()
        }
    }

    private fun sparseAt(cell: Int): Int {
        var slot = slotOf(cell)
        while (cells[slot] != FREE) {
            if (cells[slot].toInt() == cell) return stamps[slot]
            slot = (slot + 1) and (cells.size - 1)
        }
        return 0
    }

    private fun grow() {
        if (size > SPARSE_MAX) {
            val all = IntArray(SECTION_CELLS)
            for (i in cells.indices) if (cells[i] != FREE) all[cells[i].toInt()] = stamps[i]
            dense = all
            cells = EMPTY_CELLS
            stamps = EMPTY_STAMPS
            return
        }
        val oldCells = cells
        val oldStamps = stamps
        cells = ShortArray(oldCells.size shl 1) { FREE }
        stamps = IntArray(oldCells.size shl 1)
        for (i in oldCells.indices) {
            if (oldCells[i] == FREE) continue
            var slot = slotOf(oldCells[i].toInt())
            while (cells[slot] != FREE) slot = (slot + 1) and (cells.size - 1)
            cells[slot] = oldCells[i]
            stamps[slot] = oldStamps[i]
        }
    }

    private fun slotOf(cell: Int): Int = (cell * 0x9E3779B1.toInt() ushr 20) and (cells.size - 1)
}

private fun sectionKey(x: Int, y: Int, z: Int): Long = packCell(x shr 4, y shr 4, z shr 4)

private fun cellIndex(x: Int, y: Int, z: Int): Int = ((y and 15) shl 8) or ((z and 15) shl 4) or (x and 15)
