package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.rollback.BeyondHistory
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.rollback.origin.Origin
import com.tracel.engine.rollback.origin.OriginTile
import com.tracel.engine.rollback.structure.plan.PlannedTile
import com.tracel.engine.rollback.world.Rules
import java.util.*

/**
 * Takes a plan past the first thing ever logged: from there on back,
 * the world is what it was made as.
 */
internal class OriginPlanning(
    private val origin: Origin?,
    private val worldLog: WorldLog,
    private val rules: Rules,
) {
    class Outcome(val tiles: List<PlannedTile>, val beyond: BeyondHistory?)

    /**
     * Whether [filter] goes back past the first thing logged,
     * and leaves nothing out.
     */
    suspend fun reaches(filter: LookupFilter): Boolean {
        val since = filter.since
        if (origin == null || since == null || !filter.copy(world = null, until = null).leavesNothingOut()) return false
        return since < (worldLog.beganAt() ?: System.currentTimeMillis())
    }

    /**
     * [tiles] as they are when [filter] stays within history or leaves something out;
     * until when it goes is for the caller to look at.
     */
    suspend fun plan(filter: LookupFilter, tiles: List<PlannedTile>, hangingIn: Set<BlockPos>): Outcome {
        if (origin == null || !reaches(filter)) return Outcome(tiles, null)
        val began = worldLog.beganAt() ?: System.currentTimeMillis()

        val region = filter.region
        val made = origin.changesIn(filter.world, region)
        val planned = tiles.associateBy { it.create.place() }
        val places = made.mapTo(HashSet()) { it.blocks.place() }
        val merged = made.map { it.over(planned[it.blocks.place()], region, hangingIn) }
        return Outcome(
            tiles = tiles.filter { it.create.place() !in places } + merged,
            beyond = BeyondHistory(
                beganAtMillis = began,
                blocks = made.sumOf { it.unknownTo(planned[it.blocks.place()]) },
                kept = made.sumOf { it.full.size },
            ),
        )
    }

    private fun OriginTile.over(planned: PlannedTile?, region: LookupRegion?, hangingIn: Set<BlockPos>): PlannedTile {
        val create = blocks.where { !rules.isEmpty(it) }.without(hangingIn)
        val destroy = blocks.where(rules::isEmpty)
        if (planned == null) return PlannedTile(create, destroy, emptied = emptyList())
        fun PackedBlocks.left() = keeping { at -> at in full || region?.contains(at) == false && !blocks.holds(at.x, at.y, at.z) }
        return PlannedTile(
            create = planned.create.left().with(create),
            destroy = planned.destroy.left().with(destroy),
            emptied = planned.emptied,
        )
    }

    private fun OriginTile.unknownTo(planned: PlannedTile?): Int {
        if (planned == null) return blocks.size
        val known = HashMap<Int, String>()
        for (part in listOf(planned.create, planned.destroy)) {
            for (i in part.indices) known[part.cell(i)] = part.target(i).data.value
        }
        return blocks.indices.count { known[blocks.cell(it)] != blocks.target(it).data.value }
    }
}

private data class Place(val world: WorldId, val tileX: Int, val tileZ: Int)

private fun PackedBlocks.place() = Place(world, tileX, tileZ)

private inline fun PackedBlocks.keeping(keep: (BlockPos) -> Boolean): PackedBlocks {
    val kept = BitSet(size)
    for (i in indices) if (keep(at(i))) kept.set(i)
    return pick(kept)
}
