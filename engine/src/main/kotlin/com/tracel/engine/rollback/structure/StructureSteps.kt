package com.tracel.engine.rollback.structure

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.blockPos
import com.tracel.engine.model.rollback.CompositeRollbackPlan
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.BlockPos
import java.util.UUID

internal fun CompositeRollbackPlan.structure(): List<StructureStep> = Joined.of(create, destroy)

internal fun Set<HolderId>.places(): Set<BlockPos> = mapNotNullTo(HashSet()) { it.blockPos() }

/**
 * The entities these steps bring back.
 */
internal fun List<StructureStep>.spawned(): Set<UUID> =
    loose().filterIsInstance<StructureStep.SpawnEntity>().mapTo(HashSet()) { it.entity }

/**
 * The steps [leaves] picks, and the rest.
 *
 * In a tile only the cells in [places] are asked about.
 */
internal inline fun List<StructureStep>.setAside(
    places: Set<BlockPos>,
    leaves: (StructureStep) -> Boolean,
): Pair<List<StructureStep>, List<StructureStep>> {
    val aside = ArrayList<StructureStep>()
    val rest = ArrayList<List<StructureStep>>()
    for (part in parts()) {
        if (part is PackedBlocks && !part.holdsAny(places)) {
            rest += part
            continue
        }
        val [leaving, staying] = part.partition(leaves)
        aside += leaving
        rest += staying
    }
    return aside to Joined.of(rest)
}
