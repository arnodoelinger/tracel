package com.tracel.engine.rollback.structure

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.log.TileReader
import com.tracel.engine.log.TileReaders
import com.tracel.model.log.SeqSet
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.world.BlockPos
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packInTile
import java.util.concurrent.ConcurrentLinkedQueue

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
 *
 * Changes are not kept: each one moves its cell on as it is read,
 * and the last one leaves the plan.
 */
@RunsOn(ThreadContext.ASYNC)
public class TilePlanner(
    private val rules: WorldRules,
    private val hangingIn: Set<BlockPos> = emptySet(),
    internal val whole: Boolean = false,
    private val importedBelow: Long = 0L,
    private val region: LookupRegion? = null,
    private val partnerOf: (BlockPos, BlockShape) -> BlockPos? = { _, _ -> null },
) : TileReaders<PlannedTile> {
    private val rooms = ConcurrentLinkedQueue<PlanRoom>()
    private val halves = LinkedHashSet<BlockPos>()
    private var foreign = 0

    public val taken: SeqSet = SeqSet()
    public val cutOff: Set<BlockPos> get() = halves
    public val imported: Int get() = foreign

    override fun open(world: WorldId, tileX: Int, tileZ: Int, shapes: List<BlockShape>): TileReader<PlannedTile> =
        OneTile(world, tileX, tileZ, shapes, only = null)

    /**
     * This planner, but only for the picked changes in [cells].
     */
    internal fun only(cells: Set<BlockPos>): TileReaders<PlannedTile> = TileReaders { world, tileX, tileZ, shapes ->
        val here = cells.filter { it.world == world && it.x shr TILE_SHIFT == tileX && it.z shr TILE_SHIFT == tileZ }
        OneTile(world, tileX, tileZ, shapes, only = here.mapTo(HashSet()) { packInTile(it.x, it.y, it.z) })
    }

    private inner class OneTile(
        private val world: WorldId,
        private val tileX: Int,
        private val tileZ: Int,
        private val shapes: List<BlockShape>,
        private val only: Set<Int>?,
    ) : TileReader<PlannedTile> {
        private val room = rooms.poll() ?: PlanRoom(whole)
        private val empty by lazy { BooleanArray(shapes.size) { rules.isEmpty(shapes[it]) } }
        private val paired by lazy { region?.let { BooleanArray(shapes.size) { partnerOf(at(0), shapes[it]) != null } } }
        private val emptied = ArrayList<BlockPos>()
        private val cut = ArrayList<BlockPos>()
        private var steps = 0
        private var creates = 0
        private var old = 0

        override fun row(seq: Long, cell: Int, before: Int, after: Int, marks: Int) {
            val picked = marks and TileReader.PICKED != 0
            if (seq < importedBelow) {
                if (picked && only == null) old++
                return
            }
            if (marks and TileReader.CLICK != 0) return

            val section = room.section(cell)
            val mine = picked && (only == null || cell in only)
            if (mine) {
                room.take(seq)
                pick(section, cell, before, after)
            }
            if (whole) {
                val byWorld = marks and TileReader.BY_WORLD != 0
                if (byWorld && !mine) room.remember(seq, cell)
                walk(
                    section = section,
                    cell = cell,
                    seq = seq,
                    before = before,
                    after = after,
                    picked = picked,
                    byWorld = byWorld,
                )
            }
            section.seen.set(cell)
        }

        private fun pick(section: PlanSection, cell: Int, before: Int, after: Int) {
            val c = section.cells
            val i = (cell and CELL_MASK) * PlanSection.CELL
            val goesOn = section.picked.has(cell) && (follows(c[i + EXPECTED], before) || sameState(c[i + LAST_BEFORE], before))
            if (!goesOn) {
                c[i + TARGET] = before
                c[i + FIRST_AFTER] = after
            }
            c[i + EXPECTED] = after
            c[i + LAST_BEFORE] = before
            section.picked.set(cell)
        }

        private fun walk(
            section: PlanSection,
            cell: Int,
            seq: Long,
            before: Int,
            after: Int,
            picked: Boolean,
            byWorld: Boolean,
        ) {
            val c = section.chains
            val s = section.seqs
            val i = (cell and CELL_MASK) * PlanSection.CHAIN
            val q = (cell and CELL_MASK) * PlanSection.SEQS
            val last = if (section.seen.has(cell)) c[i + LINK] else 0
            val sameThing = last and LINKS != 0 && (picked || byWorld) && sameState(c[i + LATEST_AFTER], before)
            val goesOn = sameThing || last and LINKS != 0 && (picked || byWorld) &&
                    (picked && last and BY_PICK != 0 && follows(c[i + LATEST_AFTER], before) || sameState(c[i + LATEST_BEFORE], before))

            if (!goesOn) c[i + RUN_TARGET] = NONE
            if (picked && c[i + RUN_TARGET] == NONE) {
                c[i + RUN_TARGET] = before
                s[q + RUN_FIRST] = seq
            }
            val follows = picked || last and OPEN != 0 && byWorld && sameThing
            if (picked) {
                c[i + CHAIN_TARGET] = c[i + RUN_TARGET]
                s[q + CHAIN_FIRST] = s[q + RUN_FIRST]
            }
            if (follows) {
                c[i + CHAIN_EXPECTED] = after
                s[q + CHAIN_LAST] = seq
            }
            c[i + LINK] = (if (picked) BY_PICK else 0) or (if (byWorld) BY_NOBODY else 0) or (if (follows) OPEN else 0)
            c[i + LATEST_BEFORE] = before
            c[i + LATEST_AFTER] = after
            s[q + LATEST] = seq
        }

        override fun done(): PlannedTile {
            room.eachCellDown { section, cell ->
                if (section.picked.has(cell)) planCell(section, cell) else uncover(section, cell)
            }
            synchronized(this@TilePlanner) {
                room.takenInto(taken)
                halves += cut
                foreign += old
            }
            val planned = PlannedTile(
                create = packed(destroying = false),
                destroy = packed(destroying = true),
                emptied = emptied,
            )
            room.clear()
            rooms += room
            return planned
        }

        private fun planCell(section: PlanSection, cell: Int) {
            val c = section.cells
            val i = (cell and CELL_MASK) * PlanSection.CELL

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
            val target = c[i + TARGET]
            val expected = c[i + EXPECTED]
            if (empty[target] && empty[expected]) emptied += at(cell)
            if (paired != null) {
                noteHalf(cell, target)
                noteHalf(cell, c[i + FIRST_AFTER])
                noteHalf(cell, c[i + LAST_BEFORE])
                noteHalf(cell, expected)
            }
            when {
                target == expected -> uncover(section, cell)
                whole -> follow(section, cell)
                else -> step(cell, target, expected)
            }
        }

        private fun follow(section: PlanSection, cell: Int) {
            val i = (cell and CELL_MASK) * PlanSection.CHAIN
            val target = section.chains[i + CHAIN_TARGET]
            val expected = section.chains[i + CHAIN_EXPECTED]
            if (hung(cell, target)) return
            section.walked.set(cell)
            if (empty[target] && !empty[expected]) {
                room.clearedY[cell and 255] = cell shr 8
                room.clearedSince[cell and 255] = section.seqs[(cell and CELL_MASK) * PlanSection.SEQS + CHAIN_FIRST]
            }
            if (target != expected) step(cell, target, expected)
        }

        // The block right above goes, and with it what it did to this one: grass under a block turns to dirt
        private fun uncover(section: PlanSection, cell: Int) {
            if (!whole || room.clearedY[cell and 255] != (cell shr 8) + 1) return
            val c = section.chains
            val i = (cell and CELL_MASK) * PlanSection.CHAIN
            val q = (cell and CELL_MASK) * PlanSection.SEQS
            val latest = section.seqs[q + LATEST]
            if (latest < room.clearedSince[cell and 255] || c[i + LINK] and BY_NOBODY == 0) return
            val before = c[i + LATEST_BEFORE]
            val after = c[i + LATEST_AFTER]
            if (hung(cell, before) || !rules.smothers(shapes[before], shapes[after])) return
            section.seqs[q + CHAIN_FIRST] = latest
            section.seqs[q + CHAIN_LAST] = latest
            section.walked.set(cell)
            step(cell, before, after)
        }

        private fun step(cell: Int, target: Int, expected: Int) {
            if (hung(cell, target)) return
            room.step(steps++, cell, target, expected)
            if (!empty[target]) creates++
        }

        // Hangings cannot share a cell with a block. Don't fucking break them
        private fun hung(cell: Int, target: Int) = hangingIn.isNotEmpty() && !empty[target] && at(cell) in hangingIn

        private fun noteHalf(cell: Int, slot: Int) {
            if (paired?.get(slot) != true) return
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
                if (empty[room.target(i)] != destroying) continue
                n--
                cells[n] = room.cell(i)
                targets[n] = room.target(i)
                expecteds[n] = room.expected(i)
            }
            return PackedBlocks(
                world = world,
                tileX = tileX,
                tileZ = tileZ,
                shapes = shapes,
                cells = cells,
                targets = targets,
                expecteds = expecteds,
            )
        }

        private fun sameState(a: Int, b: Int) = a == b || rules.sameState(shapes[a], shapes[b])

        private fun follows(after: Int, before: Int) = after == before || rules.follows(shapes[after], shapes[before])

        private fun at(cell: Int) = BlockPos(
            world, (tileX shl TILE_SHIFT) or (cell and 15), cell shr 8, (tileZ shl TILE_SHIFT) or (cell ushr 4 and 15),
        )
    }
}
