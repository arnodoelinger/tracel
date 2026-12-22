package com.tracel.engine.rollback.structure

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.log.TileRows
import com.tracel.model.log.SeqSet
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.world.BlockPos
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packInTile

private val rooms = ThreadLocal.withInitial { Room(0) }

private const val NOWHERE = Int.MIN_VALUE
private const val KEPT_ROWS = 1 shl 18
private const val TAKEN = 128

/**
 * What to do in one tile.
 */
public class PlannedTile(
    public val create: PackedBlocks,
    public val destroy: PackedBlocks,
    public val emptied: List<BlockPos>,
) {
    internal fun with(later: PlannedTile): PlannedTile {
        val rest = without((later.create + later.destroy).mapTo(HashSet()) { it.at })
        return PlannedTile(
            create = rest.create.with(later.create),
            destroy = rest.destroy.with(later.destroy),
            emptied = rest.emptied + later.emptied,
        )
    }

    internal fun without(cells: Set<BlockPos>): PlannedTile =
        PlannedTile(
            create = create.without(cells),
            destroy = destroy.without(cells),
            emptied = emptied.filter { it !in cells },
        )
}

/**
 * Plans blocks a tile at a time, on as many threads as there are;
 * what the tiles have in common adds up here.
 */
@RunsOn(ThreadContext.ASYNC)
public class TilePlanner(
    private val rules: WorldRules,
    private val hangingIn: Set<BlockPos> = emptySet(),
    internal val whole: Boolean = false,
    private val importedBelow: Long = 0L,
    private val region: LookupRegion? = null,
    private val partnerOf: (BlockPos, BlockShape) -> BlockPos? = { _, _ -> null },
) {
    private val halves = LinkedHashSet<BlockPos>()
    private var foreign = 0

    public val taken: SeqSet = SeqSet()
    public val cutOff: Set<BlockPos> get() = halves
    public val imported: Int get() = foreign

    /**
     * Plans the picked changes of [rows], or of them only those in the cells [only] names.
     */
    public fun plan(rows: TileRows, only: Set<BlockPos>? = null): PlannedTile {
        var room = rooms.get()
        if (rows.size > room.order.size) {
            room = Room(maxOf(rows.size, room.order.size * 2))
            rooms.set(room)
        }
        val planned = OneTile(rows, only, room).plan()
        // One tile of redstone must not stay with the thread forever
        if (rows.size > KEPT_ROWS) rooms.remove()
        return planned
    }

    private inner class OneTile(private val rows: TileRows, only: Set<BlockPos>?, private val room: Room) {
        private val shapes = rows.shapes
        private val empty = BooleanArray(shapes.size) { rules.isEmpty(shapes[it]) }
        private val paired = region?.let { BooleanArray(shapes.size) { partnerOf(at(0), shapes[it]) != null } }
        private val only = only?.filter { it.world == rows.world && it.x shr TILE_SHIFT == rows.tileX && it.z shr TILE_SHIFT == rows.tileZ }
            ?.mapTo(HashSet()) { packInTile(it.x, it.y, it.z) }
        private val emptied = ArrayList<BlockPos>()
        private val cut = ArrayList<BlockPos>()
        private var steps = 0
        private var creates = 0

        fun plan(): PlannedTile {
            room.clearedY.fill(NOWHERE)
            var old = 0
            var n = 0
            for (r in 0 until rows.size) {
                if (rows.seqs[r] < importedBelow) {
                    if (only == null && marked(r, TileRows.PICKED)) old++
                } else if (!marked(r, TileRows.CLICK)) {
                    room.order[n++] = (rows.cells[r].toLong() shl 32) or r.toLong()
                }
            }
            room.order.sort(0, n)

            var end = n
            while (end > 0) {
                var start = end - 1
                while (start > 0 && cellOf(start - 1) == cellOf(end - 1)) start--
                planCell(start, end)
                end = start
            }

            synchronized(this@TilePlanner) {
                for (r in 0 until rows.size) if (marked(r, TAKEN)) taken += rows.seqs[r]
                halves += cut
                foreign += old
            }
            return PlannedTile(
                create = packed(destroying = false),
                destroy = packed(destroying = true),
                emptied = emptied,
            )
        }

        private fun planCell(start: Int, end: Int) {
            val cell = cellOf(start)
            var last = -1
            if (only == null || cell in only) for (i in start until end) if (picked(i)) {
                take(i)
                last = i
            }
            if (last < 0) return uncover(cell, end - 1)

            var first = last
            for (i in last - 1 downTo start) {
                if (!picked(i)) continue
                if (!follows(i, first) && !twice(i, first)) break
                first = i
            }

            // The result of a productive discussion with Apehum about how "t:"
            // should behave around explosions.
            //
            // The question was whether "t:10d" should mean "undo everything that happened during
            // the last ten days" or "restore the world to the state it had ten days ago". These
            // sound equivalent for ordinary changes, but they are absolutely not equivalent around
            // (!) explosions.
            //
            // For example:
            //
            //    Empty -> Block -> Empty
            //
            // If our block was placed and destroyed entirely (!) inside the selected window, restoring
            // the state from the start of the window means (!) restoring air. The rollback must not
            // recreate the block just because an explosion destroyed it later in the same window.
            //
            // In contrast:
            //
            //   Block -> Empty,
            //
            // where the block already existed when the window opened, means the state at the start
            // of the window contained the block, so the explosion must restore it.
            //
            // The important boundary is therefore the oldest matched change: "before" is the state
            // that existed immediately before the first change included by the query, while the
            // newest "after" is the state at the other end of the window. Tracel does not treat
            // the explosion itself as the thing being individually "undone".
            //
            // This also means that a block which was placed and then exploded inside the same
            // rollback window can correctly remain air. The explosion is part of the history being
            // rolled back, not an instruction to recreate every block it destroyed.
            //
            // Changing this to "restore everything destroyed by an explosion" changes the meaning of
            // time and can make rollbacks recreate objects that never existed at the beginning of the
            // selected window.
            val target = before(first)
            val expected = after(last)
            if (empty[target] && empty[expected]) emptied += at(cell)
            if (paired != null) {
                noteHalf(cell, target)
                noteHalf(cell, after(first))
                noteHalf(cell, before(last))
                noteHalf(cell, expected)
            }
            when {
                target == expected -> uncover(cell, end - 1)
                whole -> follow(cell, start, last, end)
                else -> step(cell, target, expected)
            }
        }

        private fun follow(cell: Int, start: Int, last: Int, end: Int) {
            var first = last
            for (i in last - 1 downTo start) {
                if (!picked(i) && !byWorld(i)) break
                val goesOn = sameState(after(i), before(i + 1)) || picked(i) && picked(i + 1) && follows(i, i + 1)
                if (!goesOn && !twice(i, i + 1)) break
                if (picked(i)) first = i
            }
            var newest = last
            while (newest + 1 < end && byWorld(newest + 1) && sameState(after(newest), before(newest + 1))) newest++

            val target = before(first)
            val expected = after(newest)
            if (hung(cell, target)) return
            for (i in first..newest) if (!picked(i)) take(i)
            if (empty[target] && !empty[expected]) {
                room.clearedY[cell and 255] = cell shr 8
                room.clearedSince[cell and 255] = seqOf(first)
            }
            if (target != expected) step(cell, target, expected)
        }

        // The block right above goes, and with it what it did to this one: grass under a block turns to dirt
        private fun uncover(cell: Int, latest: Int) {
            if (!whole || room.clearedY[cell and 255] != (cell shr 8) + 1) return
            if (seqOf(latest) < room.clearedSince[cell and 255] || !byWorld(latest)) return
            if (hung(cell, before(latest)) || !rules.smothers(shapes[before(latest)], shapes[after(latest)])) return
            take(latest)
            step(cell, before(latest), after(latest))
        }

        private fun step(cell: Int, target: Int, expected: Int) {
            if (hung(cell, target)) return
            room.cells[steps] = cell
            room.targets[steps] = target
            room.expecteds[steps] = expected
            steps++
            if (!empty[target]) creates++
        }

        // Hangings cannot share a cell with a block. Don't fucking break them
        private fun hung(cell: Int, target: Int) = hangingIn.isNotEmpty() && !empty[target] && at(cell) in hangingIn

        private fun noteHalf(cell: Int, slot: Int) {
            if (paired == null || !paired[slot]) return
            val half = partnerOf(at(cell), shapes[slot]) ?: return
            if (region?.contains(half) == false) cut += half
        }

        // Restoring to air is a removal, and a removal has to wait until the ledger
        // has finished emptying whatever stood there.
        private fun packed(destroying: Boolean): PackedBlocks {
            var n = if (destroying) steps - creates else creates
            val cells = IntArray(n)
            val targets = IntArray(n)
            val expecteds = IntArray(n)
            for (i in 0 until steps) {
                if (empty[room.targets[i]] != destroying) continue
                n--
                cells[n] = room.cells[i]
                targets[n] = room.targets[i]
                expecteds[n] = room.expecteds[i]
            }
            return PackedBlocks(
                world = rows.world,
                tileX = rows.tileX,
                tileZ = rows.tileZ,
                shapes = shapes,
                cells = cells,
                targets = targets,
                expecteds = expecteds,
            )
        }

        private fun sameState(a: Int, b: Int) = a == b || rules.sameState(shapes[a], shapes[b])

        private fun follows(earlier: Int, later: Int) =
            after(earlier) == before(later) || rules.follows(shapes[after(earlier)], shapes[before(later)])

        // Two reports of one change. The later one was read before the earlier one was written
        private fun twice(earlier: Int, later: Int) = sameState(before(earlier), before(later))

        private fun take(i: Int) {
            val row = room.order[i].toInt()
            rows.marks[row] = (rows.marks[row].toInt() or TAKEN).toByte()
        }

        private fun marked(row: Int, mark: Int) = rows.marks[row].toInt() and mark != 0

        private fun picked(i: Int) = marked(room.order[i].toInt(), TileRows.PICKED)
        private fun byWorld(i: Int) = marked(room.order[i].toInt(), TileRows.BY_WORLD)
        private fun cellOf(i: Int) = (room.order[i] shr 32).toInt()
        private fun seqOf(i: Int) = rows.seqs[room.order[i].toInt()]
        private fun before(i: Int) = rows.befores[room.order[i].toInt()]
        private fun after(i: Int) = rows.afters[room.order[i].toInt()]

        private fun at(cell: Int) = BlockPos(
            rows.world, (rows.tileX shl TILE_SHIFT) or (cell and 15), cell shr 8, (rows.tileZ shl TILE_SHIFT) or (cell ushr 4 and 15),
        )
    }
}

private class Room(rows: Int) {
    val order = LongArray(rows)
    val cells = IntArray(rows)
    val targets = IntArray(rows)
    val expecteds = IntArray(rows)
    val clearedY = IntArray(256)
    val clearedSince = LongArray(256)
}
