package com.tracel.engine.rollback.composer

import com.tracel.engine.rollback.RollbackHost
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.parts
import java.util.*

/**
 * Hulls the ledger will fill.
 */
public fun filledByLedger(deltas: Map<HolderId, Map<ItemKey, Long>>): Set<UUID> =
    hullsWhere(deltas) { it > 0L }

/**
 * Hulls this job withdraws from.
 */
public fun emptiedByLedger(deltas: Map<HolderId, Map<ItemKey, Long>>): Set<UUID> =
    hullsWhere(deltas) { it < 0L }

/**
 * Hulls among [uuids] the ledger still credits.
 */
public suspend fun RollbackHost.heldByLedger(uuids: Collection<UUID>): Set<UUID> {
    if (uuids.isEmpty()) return emptySet()
    val held = HashSet<UUID>(uuids.size)
    unit.atomically {
        for (uuid in uuids) {
            if (ledger.totalsAt(HolderId.Entity(uuid)).isNotEmpty()) held += uuid
        }
    }
    return held
}

/**
 * The holder the ledger books this step's hull or container under, and the placed
 * one a job's plan names it by.
 */
public fun RollbackHost.cargoHolders(step: StructureStep): Pair<HolderId, HolderId>? = when (step) {
    is StructureStep.RemoveEntity -> HolderId.Entity(step.entity) to HolderId.PlacedEntity(step.entity)
    is StructureStep.SetBlock if isAirLike(step.target) && !isAirLike(step.expected) &&
            holdsItems(step.expected.data.value) -> {
        (val world, val x, val y, val z) = step.at
        HolderId.Block(world, x, y, z) to HolderId.PlacedBlock(world, x, y, z)
    }

    else -> null
}

/**
 * Hulls and containers among [steps] that will still hold booked items once
 * the withdrawals and deliveries in [deltas] have run: removing them would
 * destroy what is left in them. Named as the job's plan names them.
 */
public suspend fun RollbackHost.leftHolding(
    steps: List<StructureStep>,
    deltas: Map<HolderId, Map<ItemKey, Long>>,
): Set<HolderId> {
    val cargo = LinkedHashMap<HolderId, HolderId>()
    for (part in steps.parts()) {
        if (part is PackedBlocks && part.expectedShapes().none { holdsItems(it.data.value) }) continue
        for (step in part) cargoHolders(step)?.let { [holder, placed] -> cargo[holder] = placed }
    }
    if (cargo.isEmpty()) return emptySet()
    val left = HashSet<HolderId>()
    unit.atomically {
        for ([holder, placed] in cargo) {
            val held = ledger.totalsAt(holder)
            if (held.isEmpty()) continue
            val moved = deltas[holder].orEmpty()
            if (held.any { [key, amount] -> amount.raw + (moved[key] ?: 0L) > 0L }) left += placed
        }
    }
    return left
}

private fun hullsWhere(deltas: Map<HolderId, Map<ItemKey, Long>>, moves: (Long) -> Boolean): Set<UUID> =
    deltas.asSequence()
        .filter { [_, moved] -> moved.values.any(moves) }
        .mapNotNull { [holder, _] -> (holder as? HolderId.Entity)?.uuid }
        .toHashSet()
