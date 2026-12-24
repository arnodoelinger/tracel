package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.log.WorldLog
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.Box
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.rollback.composer.history.History
import com.tracel.engine.rollback.structure.plan.PlannedTile
import com.tracel.engine.rollback.structure.plan.TilePlanner

/**
 * Plans the blocks a rollback picks, a tile at a time.
 */
internal class BlockPlanning(private val worldLog: WorldLog) {
    /**
     * Beds, doors and other shit are two cells, and a region can end between them:
     * the half outside is planned too, by the same filter.
     */
    suspend fun plan(planner: TilePlanner, history: History): List<PlannedTile> {
        val tiles = worldLog.tiles(history.filters, planner.whole, planner)
        val cutOff = planner.cutOff.toSet()
        if (cutOff.isEmpty()) return tiles

        val around = cutOff.groupBy { (val world, val x, val z) -> Triple(world, x shr TILE_SHIFT, z shr TILE_SHIFT) }
            .values.map(::regionAround).flatMap { region -> history.filters.map { it.copy(region = region) } }
        val halves = worldLog.tiles(around, planner.whole, planner.only(cutOff))
        return joined(tiles.map { it.without(cutOff) } + halves)
    }

    private fun joined(tiles: List<PlannedTile>): List<PlannedTile> {
        val worlds = tiles.map { it.create.world }.distinct()
        return tiles.groupBy { (val create) -> Triple(create.world, create.tileX, create.tileZ) }
            .values.map { it.reduce(PlannedTile::with) }
            .sortedWith(compareBy({ worlds.indexOf(it.create.world) }, { it.create.tileX }, { it.create.tileZ }))
    }
}

private fun regionAround(cells: List<BlockPos>): LookupRegion {
    val box = Box(
        minX = cells.minOf { it.x }, maxX = cells.maxOf { it.x },
        minY = cells.minOf { it.y }, maxY = cells.maxOf { it.y },
        minZ = cells.minOf { it.z }, maxZ = cells.maxOf { it.z },
    )
    return LookupRegion(
        world = cells.first().world,
        minTileX = box.minX shr TILE_SHIFT, maxTileX = box.maxX shr TILE_SHIFT,
        minTileZ = box.minZ shr TILE_SHIFT, maxTileZ = box.maxZ shr TILE_SHIFT,
        box = box,
    )
}
