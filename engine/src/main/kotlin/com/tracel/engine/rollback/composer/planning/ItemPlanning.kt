package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.repository.PlacedRuns
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.rollback.ledger.plan.LotPlanner
import java.util.*

/**
 * Turns transactions into a [PlannedItems]: where every lot goes home to,
 * who is gone, and what to do about it.
 *
 * Newest first, and an older one overwrites: the earliest source in the window is home.
 */
internal class ItemPlanning(
    private val ledger: LotLedger,
    private val log: TransactionLog,
) {
    suspend fun plan(
        txns: List<Transaction>,
        keepCargoOn: Set<UUID>,
        structural: Boolean,
        covered: Set<HolderId>?,
        gone: GoneEntities,
    ): PlannedItems {
        val homes = homesOf(txns, keepCargoOn)
        if (homes.isEmpty()) return PlannedItems.none

        // Read before the lots are looked up, so that a move in between makes the plan stale
        val witness = ledger.version()
        val placed = ledger.placedRuns(homes.keys)
        val holders = inheritBurns(homes, placed)
        var vanished = gone.ofNamed() + gone.ofNew(holders)

        val target = RollbackTarget.PerRoot(homes)
        val roots = homes.keys.sortedByDescending { it.raw }
        fun plannerNow() = LotPlanner(
            ledger,
            vanished = vanished,
            structural = structural,
            covered = covered,
            target = target,
        )
        var planner = plannerNow()
        var plan = planner.plan(placed)

        // The plan names holders the log never mentioned: drops from before the window
        val late = gone.ofNew(plan.holders)
        if (late.isNotEmpty()) {
            vanished = vanished + late
            planner = plannerNow()
            plan = planner.plan(placed)
        }
        return PlannedItems(plan, target, roots, vanished, witness, planner.placedAndUnreachable)
    }

    private suspend fun homesOf(txns: List<Transaction>, keepCargoOn: Set<UUID>): LinkedHashMap<LotId, HolderId> {
        val homes = LinkedHashMap<LotId, HolderId>()
        for (txn in txns) homes.rootedByTxn(txn, txn.lots, keepCargoOn)

        val unlinked = txns.filter { it.lots.isEmpty() }
        val extraLots = if (unlinked.isEmpty()) emptyMap() else log.lotsAtAll(unlinked.map { it.seq })
        for (txn in unlinked) homes.rootedByTxn(txn, extraLots[txn.seq].orEmpty(), keepCargoOn)

        // The mint half of a move the differ split: it goes out with the burn it belongs to
        homes += pairedGapMints(txns) { (val seq, val lots) -> lots.ifEmpty { extraLots[seq].orEmpty() } }
        return homes
    }

    private suspend fun inheritBurns(homes: LinkedHashMap<LotId, HolderId>, placed: PlacedRuns): Set<HolderId> {
        val holders = HashMap(ledger.currentHoldersOf(placed.rest))
        for (run in placed.runs) for (lot in run.lots) holders[LotId(lot)] = run.holder

        homes.inheritMintedBurns(holders, parentsOf(homes.keys.filter { holders[it] is HolderId.Sink }))
        return holders.values.toSet()
    }

    private suspend fun parentsOf(lots: List<LotId>): Map<LotId, LotId> {
        val parentOf = HashMap<LotId, LotId>()
        val seen = HashSet<LotId>()
        var frontier = lots
        while (frontier.isNotEmpty()) {
            val next = ArrayList<LotId>()
            for ([child, edges] in ledger.edgesIntoAll(frontier.filter { seen.add(it) })) {
                val split = edges.filterIsInstance<LotEdge.Split>().firstOrNull() ?: continue
                parentOf[child] = split.parent
                if (split.parent !in seen) next += split.parent
            }
            frontier = next
        }
        return parentOf
    }
}

private fun MutableMap<LotId, HolderId>.rootedByTxn(txn: Transaction, lots: List<FlowLot>, keepCargoOn: Set<UUID>) {
    // Same-txn mint-through mob is not a home
    val passedThrough = txn.mintedStraightThrough()
    for ((flowIndex, lotId) in lots) {
        val flow = txn.flows.getOrNull(flowIndex) ?: continue
        // Transform walk already unmakes it and returns the ingredient
        if (flow.kind == FlowKind.TRANSFORM_OUT || flow.isGapCorrection()) continue
        val seenLate = flow.isSeenLate() && flow.destination !in passedThrough
        rootedByFlow(lotId, if (seenLate) flow.destination else flow.source, passedThrough, keepCargoOn)
    }
}

// It was there before anybody looked, and there it stays
private fun Flow.isSeenLate(): Boolean =
    (source as? HolderId.Source)?.kind == SourceKind.WORLDGEN && destination !is HolderId.ItemEntity

private fun Flow.isGapCorrection(): Boolean =
    (source as? HolderId.Source)?.kind == SourceKind.UNTRACKED_GAP ||
            (destination as? HolderId.Sink)?.kind == SinkKind.UNTRACKED_GAP
