package com.tracel.engine.rollback.structure.group

import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.parts
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.entity.leashHolder
import com.tracel.model.world.entity.vehicle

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
 * These layouts as one: the blocks of all that stand alone, then those of all
 * to clear, and so on.
 */
public fun List<GroupLayout>.joined(): GroupLayout = singleOrNull() ?: GroupLayout(
    blocks = Joined.of(map { it.blocks }),
    standalone = Joined.of(map { it.standalone }),
    cleared = Joined.of(map { it.cleared }),
    gravity = Joined.of(map { it.gravity }),
    attached = Joined.of(map { it.attached }),
    removals = flatMap { it.removals },
    spawns = flatMap { it.spawns },
    anyGravity = any { it.anyGravity },
    anySolid = any { it.anySolid },
    anySnow = any { it.anySnow },
)

/**
 * Sorts [steps] into a [GroupLayout].
 */
public fun layoutOf(steps: List<StructureStep>, facts: BlockFacts): GroupLayout {
    val blocks = ArrayList<List<StructureStep.SetBlock>>()
    val placed = Array(Place.entries.size) { ArrayList<List<StructureStep.SetBlock>>() }
    val removals = ArrayList<StructureStep.RemoveEntity>()
    val spawns = ArrayList<StructureStep.SpawnEntity>()
    var anyGravity = false
    var anySolid = false
    var anySnow = false

    for (part in steps.parts()) {
        if (part is PackedBlocks) {
            blocks += part
            val targets = part.targetShapes()
            val either = targets + part.expectedShapes()
            if (either.any(facts::hasGravity)) anyGravity = true
            if (targets.any(facts::isSolid)) anySolid = true
            if (either.any(facts::isSnow)) anySnow = true
            val places = targets.mapTo(HashSet()) { placeOf(it, facts) }
            for (place in places) {
                placed[place.ordinal] += if (places.size == 1) part else part.where { placeOf(it, facts) == place }
            }
            continue
        }
        val sorted = Array(Place.entries.size) { ArrayList<StructureStep.SetBlock>() }
        val here = ArrayList<StructureStep.SetBlock>(part.size)
        for (step in part) {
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
        for (place in Place.entries) placed[place.ordinal] += sorted[place.ordinal]
    }
    return GroupLayout(
        blocks = Joined.of(blocks),
        standalone = Joined.of(placed[Place.STANDALONE.ordinal]),
        cleared = Joined.of(placed[Place.CLEARED.ordinal]),
        gravity = Joined.of(placed[Place.GRAVITY.ordinal]),
        attached = Joined.of(placed[Place.ATTACHED.ordinal]),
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
    if (spawns.none { it.shape.extras.leashHolder != null || it.shape.extras.vehicle != null }) return spawns
    val byId = spawns.associateBy { it.entity }
    val ordered = LinkedHashSet<StructureStep.SpawnEntity>()
    for (step in spawns) {
        pace()
        val chain = ArrayDeque(listOf(step))
        val seen = hashSetOf(step.entity)
        var i = 0
        while (i < chain.size) {
            val extras = chain[i++].shape.extras
            for (anchor in listOfNotNull(extras.leashHolder, extras.vehicle)) {
                if (seen.add(anchor)) byId[anchor]?.let(chain::add)
            }
        }
        ordered.addAll(chain.asReversed())
    }
    return ordered.toList()
}

private fun placeOf(target: BlockShape, facts: BlockFacts): Place = when {
    facts.standsAlone(target) -> Place.STANDALONE
    facts.isEmpty(target) -> Place.CLEARED
    facts.hasGravity(target) -> Place.GRAVITY
    else -> Place.ATTACHED
}
