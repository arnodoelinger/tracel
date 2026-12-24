package com.tracel.engine.rollback.structure.plan

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.log.readTiles
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.model.world.WorldChange
import com.tracel.engine.rollback.world.Rules
import java.util.*
import java.util.UUID

@RunsOn(ThreadContext.ASYNC)
public class StructurePlanner(private val rules: Rules) {
    /**
     * The steps to restore the world to the state at the start of the window.
     */
    public class Outcome(
        public val create: List<StructureStep>,
        public val destroy: List<StructureStep>,
        public val emptyToEmpty: Set<BlockPos>,
        public val bornAndGone: Set<UUID>,
        internal val hangingIn: Set<BlockPos>,
    ) {
        /**
         * These steps after the blocks of [tiles].
         */
        internal fun with(tiles: List<PlannedTile>): Outcome = Outcome(
            create = Joined.of(tiles.map { it.create } + listOf(create)),
            destroy = Joined.of(tiles.map { it.destroy } + listOf(destroy)),
            emptyToEmpty = tiles.flatMapTo(HashSet()) { it.emptied },
            bornAndGone = bornAndGone,
            hangingIn = hangingIn,
        )
    }

    /**
     * Plan the steps to restore the world to the state at the start of the window.
     */
    public fun plan(changes: List<WorldChange>): Pair<List<StructureStep>, List<StructureStep>> =
        planAll(changes).let { it.create to it.destroy }

    /**
     * The steps, [Outcome.emptyToEmpty] and [Outcome.bornAndGone], all in one pass over [changes].
     */
    public fun planAll(changes: List<WorldChange>): Outcome {
        val entities = planEntities(changes)
        return entities.with(changes.readTiles(TilePlanner(rules, entities.hangingIn)))
    }

    /**
     * [planAll] of the entities alone.
     */
    public fun planEntities(changes: List<WorldChange>, risen: Set<UUID> = emptySet()): Outcome {
        val create = mutableListOf<StructureStep>()
        val destroy = mutableListOf<StructureStep>()
        val bornAndGone = HashSet<UUID>()

        val entities = HashMap<UUID, Array<WorldChange>>()
        for (change in changes) {
            val subject = change.subject as? ChangeSubject.Entity ?: continue
            val slot = entities.getOrPut(subject.entity) { arrayOf(change, change) }
            if (change.seq.raw > slot[NEWEST].seq.raw) slot[NEWEST] = change
            if (change.seq.raw < slot[OLDEST].seq.raw) slot[OLDEST] = change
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
                    create += StructureStep.SpawnEntity(at, entity, before, now.takeIf { entity !in risen })
            }
        }

        val hangingIn = HashSet<BlockPos>()
        for (step in create) if (step is StructureStep.SpawnEntity && rules.isHanging(step.shape)) hangingIn += step.at
        return Outcome(
            create = create,
            destroy = destroy,
            emptyToEmpty = emptySet(),
            bornAndGone = bornAndGone,
            hangingIn = hangingIn,
        )
    }

    companion {
        private const val NEWEST = 0
        private const val OLDEST = 1
    }
}
