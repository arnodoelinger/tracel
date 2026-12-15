package com.tracel.engine.rollback.structure.space

import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldChange
import com.tracel.model.world.WorldId
import com.tracel.model.world.packCell
import com.tracel.model.world.unpackCellX
import com.tracel.model.world.unpackCellY
import com.tracel.model.world.unpackCellZ

// TODO: write some docs

private const val XZ_LIMIT = 1 shl 25
private const val Y_LIMIT = 1 shl 11

private const val MIN_CAPACITY = 16

private const val MAX_PRESIZE = 1 shl 16

private const val TILE_OFFSET = XZ_LIMIT shr 4
private const val TILE_MASK = (1L shl 22) - 1

private const val FREE = -1

private fun fits(at: BlockPos): Boolean =
    at.x >= -XZ_LIMIT && at.x < XZ_LIMIT && at.z >= -XZ_LIMIT && at.z < XZ_LIMIT && at.y >= -Y_LIMIT && at.y < Y_LIMIT

private fun pack(at: BlockPos): Long = packCell(at.x, at.y, at.z)

private fun spatial(x: Int, y: Int, z: Int): Long =
    (((x shr 4) + TILE_OFFSET).toLong() shl 42) or (((z shr 4) + TILE_OFFSET).toLong() shl 20) or
            ((y + Y_LIMIT).toLong() shl 8) or ((z and 15).toLong() shl 4) or (x and 15).toLong()

private fun spatialX(key: Long): Int = (((key ushr 42).toInt() - TILE_OFFSET) shl 4) or (key and 15).toInt()
private fun spatialZ(key: Long): Int =
    ((((key ushr 20) and TILE_MASK).toInt() - TILE_OFFSET) shl 4) or ((key ushr 4) and 15).toInt()

private fun spatialY(key: Long): Int = ((key ushr 8) and 0xFFF).toInt() - Y_LIMIT

private fun hash(key: Long): Int {
    var h = key * -7046029254386353131L
    h = h xor (h ushr 29)
    return (h xor (h ushr 32)).toInt()
}

internal class CellEnds(changes: List<WorldChange>, private val follows: (earlier: WorldChange, later: WorldChange) -> Boolean) {
    private val changes: List<WorldChange> = if (changes is RandomAccess) changes else ArrayList(changes)
    private val link = IntArray(this.changes.size) { FREE }
    private val worlds = LinkedHashMap<WorldId, Cells>()
    private val far = LinkedHashMap<BlockPos, IntArray>()
    private var lastWorld: WorldId? = null
    private var lastCells: Cells? = null

    companion {
        private const val OLDEST = 0
        private const val NEWEST = 1
        private const val HEAD = 2
    }

    fun note(index: Int) {
        val at = changes[index].at
        if (!fits(at)) {
            val ends = far.getOrPut(at) { intArrayOf(index, index, FREE) }
            if (newer(index, ends[NEWEST])) ends[NEWEST] = index
            if (older(index, ends[OLDEST])) ends[OLDEST] = index
            link[index] = ends[HEAD]
            ends[HEAD] = index
            return
        }
        cellsOf(at.world).note(pack(at), index)
    }

    fun forEach(visit: (oldest: WorldChange, newest: WorldChange) -> Unit) {
        for (cells in worlds.values) cells.forEach { oldest, newest, head -> visit(changes[runStart(oldest, newest, head)], changes[newest]) }
        for (ends in far.values) visit(changes[runStart(ends[OLDEST], ends[NEWEST], ends[HEAD])], changes[ends[NEWEST]])
    }

    private fun runStart(oldest: Int, newest: Int, head: Int): Int {
        if (oldest == newest) return oldest
        var count = 0
        var at = head
        while (at != FREE) {
            count++
            at = link[at]
        }
        val all = IntArray(count)
        at = head
        for (i in count - 1 downTo 0) {
            all[i] = at
            at = link[at]
        }
        // Oldest first; equal seqs keep the order they were noted in, so the oldest end stays the oldest
        val sorted = all.sortedBy { changes[it].seq.raw }
        var start = sorted.last()
        for (i in sorted.size - 2 downTo 0) {
            if (!follows(changes[sorted[i]], changes[start])) break
            start = sorted[i]
        }
        return start
    }

    private fun cellsOf(world: WorldId): Cells {
        val last = lastCells
        if (last != null && world == lastWorld) return last
        val cells = worlds.getOrPut(world) { Cells(if (worlds.isEmpty()) changes.size else changes.size.coerceAtMost(MAX_PRESIZE)) }
        lastWorld = world
        lastCells = cells
        return cells
    }

    private fun newer(index: Int, than: Int): Boolean = changes[index].seq.raw > changes[than].seq.raw

    private fun older(index: Int, than: Int): Boolean = changes[index].seq.raw < changes[than].seq.raw

    private inner class Cells(expected: Int) {
        private var keys: LongArray
        private var oldest: IntArray
        private var newest: IntArray
        private var head: IntArray
        private var order: IntArray
        private var mask: Int
        private var size = 0

        init {
            @Suppress("CAN_BE_VAL")
            var capacity = MIN_CAPACITY
            while (capacity < expected * 2) capacity = capacity shl 1
            keys = LongArray(capacity)
            oldest = IntArray(capacity) { FREE }
            newest = IntArray(capacity)
            head = IntArray(capacity)
            order = IntArray(capacity / 2)
            mask = capacity - 1
        }

        fun note(key: Long, index: Int) {
            if ((size + 1) * 2 > keys.size) grow()
            var slot = hash(key) and mask
            while (oldest[slot] != FREE) {
                if (keys[slot] == key) {
                    if (newer(index, newest[slot])) newest[slot] = index
                    if (older(index, oldest[slot])) oldest[slot] = index
                    link[index] = head[slot]
                    head[slot] = index
                    return
                }
                slot = (slot + 1) and mask
            }
            keys[slot] = key
            oldest[slot] = index
            newest[slot] = index
            head[slot] = index
            if (size == order.size) order = order.copyOf(size * 2)
            order[size++] = slot
        }

        fun forEach(visit: (oldest: Int, newest: Int, head: Int) -> Unit) {
            val keys = LongArray(size)
            for (i in 0 until size) {
                val key = this.keys[order[i]]
                keys[i] = spatial(unpackCellX(key), unpackCellY(key), unpackCellZ(key)) xor Long.MIN_VALUE
            }
            keys.sort()
            for (i in keys.indices) {
                val at = keys[i] xor Long.MIN_VALUE
                val slot = slotOf(packCell(spatialX(at), spatialY(at), spatialZ(at)))
                visit(oldest[slot], newest[slot], head[slot])
            }
        }

        private fun slotOf(key: Long): Int {
            var slot = hash(key) and mask
            while (keys[slot] != key || oldest[slot] == FREE) slot = (slot + 1) and mask
            return slot
        }

        private fun grow() {
            val oldKeys = keys
            val oldOldest = oldest
            val oldNewest = newest
            val oldHead = head
            val capacity = keys.size shl 1
            keys = LongArray(capacity)
            oldest = IntArray(capacity) { FREE }
            newest = IntArray(capacity)
            head = IntArray(capacity)
            mask = capacity - 1
            for (i in 0 until size) {
                val from = order[i]
                var slot = hash(oldKeys[from]) and mask
                while (oldest[slot] != FREE) slot = (slot + 1) and mask
                keys[slot] = oldKeys[from]
                oldest[slot] = oldOldest[from]
                newest[slot] = oldNewest[from]
                head[slot] = oldHead[from]
                order[i] = slot
            }
        }
    }
}
