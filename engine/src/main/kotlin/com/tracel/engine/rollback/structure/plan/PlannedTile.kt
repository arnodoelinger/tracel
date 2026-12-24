package com.tracel.engine.rollback.structure.plan

import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.world.BlockPos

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
