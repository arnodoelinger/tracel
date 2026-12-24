package com.tracel.engine.rollback.material

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.world.Rules
import java.util.UUID

/**
 * What the ledger says is inside the containers and hulls a job is about to take away.
 */
internal class Cargo(
    private val ledger: LotLedger,
    private val rules: Rules,
) {
    /**
     * Hulls among [uuids] the ledger still credits.
     */
    suspend fun heldBy(uuids: Collection<UUID>): Set<UUID> {
        if (uuids.isEmpty()) return emptySet()
        return ledger.atomically {
            uuids.filterTo(HashSet()) { ledger.totalsAt(HolderId.Entity(it)).isNotEmpty() }
        }
    }

    /**
     * Hulls and containers among [steps] that will still hold booked items once
     * the withdrawals and deliveries in [deltas] have run: removing them would
     * destroy what is left in them.
     *
     * Named as the job's plan names them.
     */
    suspend fun leftIn(steps: List<StructureStep>, deltas: Deltas): Set<HolderId> {
        val holders = LinkedHashMap<HolderId, HolderId>()
        for (part in steps.parts()) {
            if (part is PackedBlocks && part.expectedShapes().none { rules.holdsItems(it) }) continue
            for (step in part) holdersOf(step)?.let { [holder, placed] -> holders[holder] = placed }
        }
        if (holders.isEmpty()) return emptySet()
        return ledger.atomically {
            holders.entries.filter { [holder, _] -> staysFull(holder, deltas[holder].orEmpty()) }
                .mapTo(HashSet()) { it.value }
        }
    }

    /**
     * The name the job's plan has for the hull or container [step] takes away, if it is one.
     */
    fun placedName(step: StructureStep): HolderId? = holdersOf(step)?.second

    private suspend fun staysFull(holder: HolderId, moved: Map<ItemKey, Long>): Boolean =
        ledger.totalsAt(holder).any { [key, amount] -> amount.raw + (moved[key] ?: 0L) > 0L }

    // Who the ledger books it under, and the placed one a plan names it by
    private fun holdersOf(step: StructureStep): Pair<HolderId, HolderId>? = when (step) {
        is StructureStep.RemoveEntity -> HolderId.Entity(step.entity) to HolderId.PlacedEntity(step.entity)
        is StructureStep.SetBlock if rules.isEmpty(step.target) && !rules.isEmpty(step.expected) &&
                rules.holdsItems(step.expected) -> HolderId.Block(step.at) to HolderId.PlacedBlock(step.at)

        else -> null
    }
}
