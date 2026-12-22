package com.tracel.engine.rollback.survey

import com.tracel.annotations.Unstable
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.composer.RollbackComposer
import com.tracel.engine.rollback.structure.PlannedTile
import com.tracel.engine.rollback.structure.TilePlanner
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos
import com.tracel.model.world.Box
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.WorldChange

@Unstable
private val LAYS_A_TRAIL = setOf("snow_golem")

/**
 * What asks for everything the golems born among [changes] laid down, wherever they went;
 * `null` if none was born.
 */
internal fun trailOf(changes: List<WorldChange>, window: LookupFilter): LookupFilter? {
    val layers = HashSet<HolderId>()
    for (change in changes) {
        (val entity, val type, val before) = change.subject as? ChangeSubject.Entity ?: continue
        if (before == null && type.value.substringAfter(':') in LAYS_A_TRAIL) layers += HolderId.Entity(entity)
    }
    if (layers.isEmpty()) return null
    return window.copy(holders = layers, region = null, actions = emptySet(), materials = emptySet())
}

/**
 * Plans the blocks [window] and [trail] pick.
 *
 * Beds, doors and other shit are two cells, and a region can end between them:
 * the half outside is planned too, by the same filter.
 */
internal suspend fun RollbackComposer.planTiles(
    planner: TilePlanner,
    window: LookupFilter,
    trail: LookupFilter?,
): List<PlannedTile> {
    val tiles = host.worldLog.tiles(listOfNotNull(window, trail), planner.whole) { planner.plan(it) }
    val cutOff = planner.cutOff.toSet()
    if (cutOff.isEmpty()) return tiles

    val around = cutOff.groupBy { (val world, val x, val z) -> Triple(world, x shr TILE_SHIFT, z shr TILE_SHIFT) }
        .values.map(::regionAround).flatMap { region -> listOfNotNull(window, trail).map { it.copy(region = region) } }
    val halves = host.worldLog.tiles(around, planner.whole) { planner.plan(it, cutOff) }

    val all = tiles.map { it.without(cutOff) } + halves
    val worlds = all.map { it.create.world }.distinct()
    return all.groupBy { (val create) -> Triple(create.world, create.tileX, create.tileZ) }
        .values.map { it.reduce(PlannedTile::with) }
        .sortedWith(compareBy({ worlds.indexOf(it.create.world) }, { it.create.tileX }, { it.create.tileZ }))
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
