package com.tracel.engine.rollback.structure.group

import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.parts
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.entity.leashHolder
import com.tracel.model.world.entity.vehicle
import java.util.UUID

private enum class Place { STANDALONE, CLEARED, GRAVITY, ATTACHED }

/**
 * One group's steps, sorted by what each needs before it can be written.
 *
 * Blocks that stand alone go first, then the cells to clear, then those that hang on others,
 * falling ones last; entities are apart.
 */
public class GroupLayout(
    public val blocks: List<StructureStep.SetBlock>,
    public val standalone: List<StructureStep.SetBlock>,
    public val cleared: List<StructureStep.SetBlock>,
    public val gravity: List<StructureStep.SetBlock>,
    public val attached: List<StructureStep.SetBlock>,
    public val removals: List<StructureStep.RemoveEntity>,
    public val spawns: List<StructureStep.SpawnEntity>,
    public val anyGravity: Boolean,
    public val anySolid: Boolean,
    public val anySnow: Boolean,
) {
    /**
     * This layout without the blocks that fill a cell where something in [hung]
     * still hangs, and those blocks.
     */
    public suspend fun withoutHangingIn(
        hung: Set<BlockPos>,
        facts: BlockFacts,
        pace: suspend () -> Unit,
    ): Pair<GroupLayout, List<StructureStep.SetBlock>> {
        val blocked = ArrayList<StructureStep.SetBlock>()
        suspend fun kept(list: List<StructureStep.SetBlock>): List<StructureStep.SetBlock> {
            val out = ArrayList<List<StructureStep.SetBlock>>()
            for (part in list.parts()) {
                pace()
                if (part is PackedBlocks && !part.holdsAny(hung)) {
                    out += part
                    continue
                }
                val some = ArrayList<StructureStep.SetBlock>(part.size)
                for (step in part) {
                    pace()
                    if (facts.isSolid(step.target) && step.at in hung) blocked += step else some += step
                }
                out += some
            }
            return Joined.of(out)
        }
        val rest = GroupLayout(
            blocks = blocks,
            standalone = kept(standalone),
            cleared = cleared,
            gravity = kept(gravity),
            attached = kept(attached),
            removals = removals,
            spawns = spawns,
            anyGravity = anyGravity,
            anySolid = anySolid,
            anySnow = anySnow,
        )
        return rest to blocked
    }
}

/**
 * Sorts [steps] into a [GroupLayout]; [pace] gives the tick back when it is spent.
 */
public suspend fun layoutOf(steps: List<StructureStep>, facts: BlockFacts, pace: suspend () -> Unit): GroupLayout {
    val blocks = ArrayList<List<StructureStep.SetBlock>>()
    val standalone = ArrayList<List<StructureStep.SetBlock>>()
    val cleared = ArrayList<List<StructureStep.SetBlock>>()
    val gravity = ArrayList<List<StructureStep.SetBlock>>()
    val attached = ArrayList<List<StructureStep.SetBlock>>()
    val removals = ArrayList<StructureStep.RemoveEntity>()
    val spawns = ArrayList<StructureStep.SpawnEntity>()
    var anyGravity = false
    var anySolid = false
    var anySnow = false

    for (part in steps.parts()) {
        if (part is PackedBlocks) {
            pace()
            blocks += part
            val either = part.targetShapes() + part.expectedShapes()
            if (either.any(facts::hasGravity)) anyGravity = true
            if (part.targetShapes().any(facts::isSolid)) anySolid = true
            if (either.any(facts::isSnow)) anySnow = true
            standalone += part.where { placeOf(it, facts) == Place.STANDALONE }
            cleared += part.where { placeOf(it, facts) == Place.CLEARED }
            gravity += part.where { placeOf(it, facts) == Place.GRAVITY }
            attached += part.where { placeOf(it, facts) == Place.ATTACHED }
            continue
        }
        val sorted = Array(Place.entries.size) { ArrayList<StructureStep.SetBlock>() }
        val here = ArrayList<StructureStep.SetBlock>(part.size)
        for (step in part) {
            pace()
            when (step) {
                is StructureStep.SetBlock -> {
                    here += step
                    if (facts.hasGravity(step.target) || facts.hasGravity(step.expected)) anyGravity = true
                    if (facts.isSolid(step.target)) anySolid = true
                    if (facts.isSnow(step.target) || facts.isSnow(step.expected)) anySnow = true
                    sorted[placeOf(step.target, facts).ordinal] += step
                }
                is StructureStep.RemoveEntity -> removals += step
                is StructureStep.SpawnEntity -> spawns += step
            }
        }
        blocks += here
        standalone += sorted[Place.STANDALONE.ordinal]
        cleared += sorted[Place.CLEARED.ordinal]
        gravity += sorted[Place.GRAVITY.ordinal]
        attached += sorted[Place.ATTACHED.ordinal]
    }
    return GroupLayout(
        blocks = Joined.of(blocks),
        standalone = Joined.of(standalone),
        cleared = Joined.of(cleared),
        gravity = Joined.of(gravity),
        attached = Joined.of(attached),
        removals = removals,
        spawns = spawns,
        anyGravity = anyGravity,
        anySolid = anySolid,
        anySnow = anySnow,
    )
}

/**
 * [spawns] with those that others are tied to first: the leash knot or the vehicle
 * has to be there before what hangs on it.
 */
public suspend fun spawnOrder(
    spawns: List<StructureStep.SpawnEntity>,
    pace: suspend () -> Unit,
): List<StructureStep.SpawnEntity> {
    val anchors = HashSet<UUID>()
    for (step in spawns) {
        pace()
        step.shape.extras.leashHolder?.let(anchors::add)
        step.shape.extras.vehicle?.let(anchors::add)
    }
    return if (anchors.isEmpty()) spawns else spawns.sortedBy { if (it.entity in anchors) 0 else 1 }
}

private fun placeOf(target: BlockShape, facts: BlockFacts): Place = when {
    facts.standsAlone(target) -> Place.STANDALONE
    facts.isEmpty(target) -> Place.CLEARED
    facts.hasGravity(target) -> Place.GRAVITY
    else -> Place.ATTACHED
}
