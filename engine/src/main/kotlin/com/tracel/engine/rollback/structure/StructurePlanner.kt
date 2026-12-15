package com.tracel.engine.rollback.structure

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.log.BlockEnds
import com.tracel.engine.rollback.structure.space.CellEnds
import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.WorldChange
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.unpackCellX
import com.tracel.platform.common.collection.LongHashSet
import com.tracel.model.world.unpackCellY
import com.tracel.model.world.unpackCellZ
import java.util.*

@RunsOn(ThreadContext.ASYNC)
public class StructurePlanner(private val rules: WorldRules) {
    /**
     * The steps to restore the world to the state at the start of the window.
     */
    public class Outcome(
        public val create: List<StructureStep>,
        public val destroy: List<StructureStep>,
        public val emptyToEmpty: Set<BlockPos>,
        public val bornAndGone: Set<UUID>,
    )

    /**
     * Plan the steps to restore the world to the state at the start of the window.
     */
    public fun plan(changes: List<WorldChange>): Pair<List<StructureStep>, List<StructureStep>> =
        planAll(changes).let { it.create to it.destroy }

    /**
     * The steps, [Outcome.emptyToEmpty] and [Outcome.bornAndGone], all in one pass over [changes].
     */
    public fun planAll(changes: List<WorldChange>): Outcome {
        val create = mutableListOf<StructureStep>()
        val destroy = mutableListOf<StructureStep>()
        val emptyToEmpty = HashSet<BlockPos>()
        val bornAndGone = HashSet<UUID>()

        val cells = CellEnds(changes) { earlier, later ->
            val before = (later.subject as ChangeSubject.Block).before
            val after = (earlier.subject as ChangeSubject.Block).after
            before == after || rules.isEmpty(before) || rules.sameBlock(before, after)
        }
        val entities = HashMap<UUID, Array<WorldChange>>()
        for ([index, change] in changes.withIndex()) {
            when (val subject = change.subject) {
                is ChangeSubject.Block -> cells.note(index)
                is ChangeSubject.Entity -> {
                    val slot = entities.getOrPut(subject.entity) { arrayOf(change, change) }
                    if (change.seq.raw > slot[NEWEST].seq.raw) slot[NEWEST] = change
                    if (change.seq.raw < slot[OLDEST].seq.raw) slot[OLDEST] = change
                }
            }
        }

        val shapes = HashMap<BlockShape, BlockShape>()

        cells.forEach { (val at, val subject1 = subject), newest ->
            val subject = subject1 as ChangeSubject.Block
            val expected = (newest.subject as ChangeSubject.Block).after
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
            val target = subject.before
            if (rules.isEmpty(target) && rules.isEmpty(expected)) emptyToEmpty += at
            if (target == expected) return@forEach
            val step = StructureStep.SetBlock(
                at,
                shapes.getOrPut(target) { target },
                shapes.getOrPut(expected) { expected },
            )

            // Restoring to air is a removal, and a removal has to wait until the ledger
            // has finished emptying whatever stood there.
            if (rules.isEmpty(target)) destroy += step else create += step
        }

        for (slot in entities.values) {
            (val at, val subject) = slot[OLDEST]
            val newest = slot[NEWEST]
            (val entity, val before) = subject as ChangeSubject.Entity
            val now = (newest.subject as ChangeSubject.Entity).after
            if (before == null && now == null) bornAndGone += entity
            when {
                now == null -> {
                    // Lived at window open: put it back. Came and went inside the window, however
                    // it went: leave it gone, same as a block placed and blown up. Respawning it
                    // handed the placer the item back and hung the frame too, and re-armed crystals.
                    if (before != null && !rules.isMovingBlock(before)) {
                        create += StructureStep.SpawnEntity(at, entity, before)
                    }
                }

                before == null -> {
                    val remove = StructureStep.RemoveEntity(at, entity, now)
                    // Falling sand still here when the block returns drops as an item.
                    // Remove it in create so undo spawns it after the block is gone again.
                    // Hangings: same trap, nail included.
                    if (rules.isMovingBlock(now) || rules.dropsWhenBlockReturns(now)) create += remove else destroy += remove
                }

                before != now ->
                    // Still standing: change-in-place; undo puts the newer shape back
                    create += StructureStep.SpawnEntity(at, entity, before, now)
            }
        }

        // Hangings cannot share a cell with a block. Don't fucking break them.
        val hangingIn = HashSet<BlockPos>()
        for (step in create) if (step is StructureStep.SpawnEntity && rules.isHanging(step.shape)) hangingIn += step.at
        if (hangingIn.isNotEmpty()) {
            create.removeAll { it is StructureStep.SetBlock && it.at in hangingIn && !rules.isEmpty(it.target) }
        }

        return Outcome(create, destroy, emptyToEmpty, bornAndGone)
    }

    /**
     * [planAll] over cell [ends] read as columns, and [rest] read as changes: partners, trails
     * and entities.
     *
     * Basically the same steps, but without a change object or a hash entry per cell;
     * the column steps keep the order [ends] came in.
     */
    public fun planEnds(ends: List<BlockEnds>, rest: List<WorldChange>): Outcome {
        val others = planAll(rest)
        val hangingIn = HashSet<BlockPos>()
        for (step in others.create) if (step is StructureStep.SpawnEntity && rules.isHanging(step.shape)) hangingIn += step.at

        val total = ends.sumOf { it.size }
        val create = ArrayList<StructureStep>(total + others.create.size)
        val destroy = ArrayList<StructureStep>(others.destroy.size + 16)
        val emptyToEmpty = HashSet(others.emptyToEmpty)
        for (world in ends) {
            val shapes = world.shapes
            val empty = BooleanArray(shapes.size) { rules.isEmpty(shapes[it]) }
            // follows(earlier, later)
            val same = LongHashSet()
            val apart = LongHashSet()
            fun sameBlock(later: Int, earlier: Int): Boolean {
                val pair = (later.toLong() shl 32) or earlier.toLong()
                if (pair in same) return true
                if (pair in apart) return false
                return rules.sameBlock(shapes[later], shapes[earlier]).also { if (it) same += pair else apart += pair }
            }
            for (i in 0 until world.size) {
                val ob = world.oldestBefore[i]
                val oa = world.oldestAfter[i]
                val nb = world.newestBefore[i]
                val expected = world.newestAfter[i]
                val target = if (nb == oa || empty[nb] || sameBlock(nb, oa)) ob else nb
                val key = world.cells[i]
                if (empty[target] && empty[expected]) emptyToEmpty += at(world, key)
                if (target == expected) continue
                val at = at(world, key)
                if (!empty[target] && at in hangingIn) continue
                val step = StructureStep.SetBlock(at, shapes[target], shapes[expected])
                if (empty[target]) destroy += step else create += step
            }
        }
        create += others.create
        destroy += others.destroy
        return Outcome(create, destroy, emptyToEmpty, others.bornAndGone)
    }

    private fun at(world: BlockEnds, key: Long) = BlockPos(world.world, unpackCellX(key), unpackCellY(key), unpackCellZ(key))

    companion {
        private const val NEWEST = 0
        private const val OLDEST = 1
    }
}
