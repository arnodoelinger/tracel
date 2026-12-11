package com.tracel.engine.rollback.structure.group

import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.model.world.entity.leashHolder
import com.tracel.model.world.entity.vehicle
import java.util.UUID

/**
 * One group's steps, sorted by what each needs before it can be written.
 *
 * Blocks that stand alone go first, then those that hang on others, falling ones
 * last; entities are apart.
 */
public class GroupLayout(
    public val blocks: List<StructureStep.SetBlock>,
    public val standalone: List<StructureStep.SetBlock>,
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
            val out = ArrayList<StructureStep.SetBlock>(list.size)
            for (step in list) {
                pace()
                if (facts.isSolid(step.target) && step.at in hung) blocked += step else out += step
            }
            return out
        }
        val rest = GroupLayout(blocks, kept(standalone), kept(gravity), kept(attached), removals, spawns, anyGravity, anySolid, anySnow)
        return rest to blocked
    }
}

/**
 * Sorts [steps] into a [GroupLayout]; [pace] gives the tick back when it is spent.
 */
public suspend fun layoutOf(steps: List<StructureStep>, facts: BlockFacts, pace: suspend () -> Unit): GroupLayout {
    val blocks = ArrayList<StructureStep.SetBlock>(steps.size)
    val standalone = ArrayList<StructureStep.SetBlock>(steps.size)
    val gravity = ArrayList<StructureStep.SetBlock>()
    val attached = ArrayList<StructureStep.SetBlock>()
    val removals = ArrayList<StructureStep.RemoveEntity>()
    val spawns = ArrayList<StructureStep.SpawnEntity>()
    var anyGravity = false
    var anySolid = false
    var anySnow = false
    for (step in steps) {
        pace()
        when (step) {
            is StructureStep.SetBlock -> {
                blocks += step
                if (facts.hasGravity(step.target) || facts.hasGravity(step.expected)) anyGravity = true
                if (facts.isSolid(step.target)) anySolid = true
                if (facts.isSnow(step.target) || facts.isSnow(step.expected)) anySnow = true
                when {
                    facts.standsAlone(step.target) -> standalone += step
                    facts.hasGravity(step.target) -> gravity += step
                    else -> attached += step
                }
            }

            is StructureStep.RemoveEntity -> removals += step
            is StructureStep.SpawnEntity -> spawns += step
        }
    }
    return GroupLayout(blocks, standalone, gravity, attached, removals, spawns, anyGravity, anySolid, anySnow)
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
