package com.tracel.plugin.rollback.structure

import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.world.BlockPos
import com.tracel.plugin.bukkit.world.ownsChunkAt
import com.tracel.plugin.services.monitoring.TickBudgets
import java.util.concurrent.atomic.AtomicIntegerArray

private const val CLAIM_CHECK_EVERY = 16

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
internal fun <T : StructureStep> StructureRestorer.claim(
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

/**
 * Claim owned groups without touching the world.
 */
private fun <T : StructureStep> claimOwned(
    index: Int,
    groups: List<List<T>>,
    claimed: AtomicIntegerArray,
    ready: AtomicIntegerArray?,
    stop: () -> Boolean,
    owns: (T) -> Boolean,
): List<T> {
    if (claimed.get(index) != 0) return emptyList()
    val mine = ArrayList<T>()
    var stopped = false
    for (other in groups.indices) {
        if (other != index) {
            if (stopped) continue
            if (other and (CLAIM_CHECK_EVERY - 1) == 0 && stop()) {
                stopped = true
                continue
            }
        }
        if (other != index && (
                    claimed.get(other) != 0 ||
                            (ready != null && ready.get(other) == 0) ||
                            !owns(groups[other].first())
                    )
        ) continue
        if (!claimed.compareAndSet(other, 0, 1)) continue
        mine.addAll(groups[other])
    }
    return mine
}
