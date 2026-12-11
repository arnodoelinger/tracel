package com.tracel.plugin.bukkit.rollback.structure.region

import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.plugin.bukkit.world.ownsChunkAt
import com.tracel.plugin.rollback.StructureRestorer
import com.tracel.plugin.services.monitoring.TickBudgets
import com.tracel.engine.rollback.structure.group.claimOwned
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * Despawn a sailed boat on its current chunk.
 */
internal fun StructureRestorer.dispatchAt(step: StructureStep): BlockPos {
    if (step is StructureStep.RemoveEntity) {
        val here = services.listeners.whereabouts.at(step.entity) ?: return step.at
        return BlockPos(here.world, here.x, here.y, here.z)
    }
    return step.at
}

/**
 * Claim every group this `Folia` region thread owns, for as long as
 * the tick has budget.
 */
internal fun <T : StructureStep> StructureRestorer.claimGroups(
    index: Int,
    groups: List<List<T>>,
    claimed: AtomicIntegerArray,
    ready: AtomicIntegerArray? = null,
): List<T> {
    val budget = TickBudgets.here()
    budget?.begin()
    try {
        return claimOwned(index, groups, claimed, ready, { budget?.exhausted() == true }) { ownsChunkAt(dispatchAt(it)) }
    } finally {
        budget?.end()
    }
}
