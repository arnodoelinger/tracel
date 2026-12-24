package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.rollback.placedHolder
import com.tracel.engine.model.world.TILE_SHIFT

/**
 * Everything a plan writes over, by the names it holds things under, and what is in flight.
 *
 * Tiles stay packed: a plan has millions of cells, and few are asked about.
 */
internal class CoveredPlaces(private val steps: List<StructureStep>, private val live: Set<HolderId>) : AbstractSet<HolderId>() {
    private val tiles by lazy {
        steps.parts().filterIsInstance<PackedBlocks>().groupBy { Triple(it.world, it.tileX, it.tileZ) }
    }

    private val rest by lazy {
        val holders = HashSet(live)
        for (part in steps.parts()) if (part !is PackedBlocks) part.mapTo(holders) { it.placedHolder() }
        holders
    }

    private val all by lazy { steps.mapTo(HashSet()) { it.placedHolder() } + live }

    override val size: Int get() = all.size

    override fun iterator(): Iterator<HolderId> = all.iterator()

    override fun contains(element: HolderId): Boolean {
        if (element in rest) return true
        (val world, val x, val y, val z) = (element as? HolderId.PlacedBlock)?.pos ?: return false
        return tiles[Triple(world, x shr TILE_SHIFT, z shr TILE_SHIFT)]?.any { it.holds(x, y, z) } == true
    }
}
