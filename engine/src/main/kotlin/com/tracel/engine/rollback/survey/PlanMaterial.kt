package com.tracel.engine.rollback.survey

import com.tracel.engine.rollback.composer.RollbackComposer
import com.tracel.engine.rollback.plan.RollbackPlanner
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.flow.FlowLot
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.holder.SourceKind
import com.tracel.model.holder.namedByEntity
import com.tracel.model.lot.LotEdge
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackTarget
import com.tracel.model.transaction.Transaction
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.*

/**
 * Everything the material half of a plan needs, worked out on its own thread.
 */
public data class MaterialSurvey(
    val plan: RollbackPlan,
    val target: RollbackTarget,
    val roots: List<LotId>,
    val vanished: Set<HolderId>,
    val witness: Long?,
    val placedAndUnreachable: Int = 0,
)

public val NO_MATERIAL: MaterialSurvey = MaterialSurvey(
    RollbackPlan(emptyList()),
    RollbackTarget.PerRoot(emptyMap()),
    emptyList(),
    emptySet(),
    null,
)

/**
 * Turns the windowed transactions into a [MaterialSurvey]: where every lot roots,
 * what vanished, what to replay.
 */
public suspend fun RollbackComposer.planMaterial(
    txns: List<Transaction>,
    keepCargoOn: Set<UUID> = emptySet(),
    structural: Boolean = true,
    covered: Set<HolderId>? = null,
    census: Deferred<Set<HolderId>>? = null,
): MaterialSurvey = coroutineScope {

    // Census candidates from the log + current holders, before the graph walk. Asking after
    // planning serialized a thread hop behind the walk and then walked twice.
    val candidates = HashSet(censusCandidates(txns))
    // Asked now, beside the storage reads below: the hop is a region tick, and it waited for them for nothing
    val fromLog = candidates.toSet()
    val early = census ?: if (fromLog.isEmpty()) null else async { worldCensus.vanishedEntities(fromLog) }

    val byRoot = LinkedHashMap<LotId, HolderId>()
    for (txn in txns) byRoot.rootedByTxn(txn, txn.lots, keepCargoOn)

    // Finish linkage before the vanished census — storage ms vs. a region tick, twice
    val unlinked = txns.filter { it.lots.isEmpty() }
    val extraLots = if (unlinked.isEmpty()) emptyMap() else host.log.lotsAtAll(unlinked.map { it.seq })
    for (txn in unlinked) byRoot.rootedByTxn(txn, extraLots[txn.seq].orEmpty(), keepCargoOn)

    // The mint half of a move the differ split: it goes out with the burn it belongs to
    val paired = pairedGapMints(txns) { (val seq, val lots) -> lots.ifEmpty { extraLots[seq].orEmpty() } }
    for ([lot, dest] in paired) byRoot[lot] = dest

    if (byRoot.isNotEmpty()) candidates += inheritBurns(byRoot)

    val checked = run {
        val later = candidates - fromLog
        early?.await().orEmpty() + (if (later.isEmpty()) emptySet() else worldCensus.vanishedEntities(later))
    }

    val target = RollbackTarget.PerRoot(byRoot)
    val roots = byRoot.keys.sortedByDescending { it.raw }
    if (roots.isEmpty()) return@coroutineScope MaterialSurvey(
        RollbackPlan(emptyList()),
        target,
        roots,
        emptySet(),
        null
    )

    val witness = host.ledger.version()
    var vanished = checked
    fun plannerNow() = RollbackPlanner(
        host.ledger,
        vanished = vanished,
        structural = structural,
        covered = covered,
        target = target,
    )
    var planner = plannerNow()
    var plan = planner.plan(roots)

    // Holders the plan named that the log never mentioned (pre-window drops).
    // Replan only if vanished.
    val unchecked = plan.holders.filterTo(HashSet()) { it.namedByEntity() && it !in candidates }
    val late = if (unchecked.isEmpty()) emptySet() else worldCensus.vanishedEntities(unchecked)
    if (late.isNotEmpty()) {
        vanished = vanished + late
        planner = plannerNow()
        plan = planner.plan(roots)
    }

    MaterialSurvey(plan, target, roots, vanished, witness, planner.placedAndUnreachable)
}

/**
 * The entities the log names as holders:
 * what the census has to look for, known before anything is planned.
 */
public fun censusCandidates(txns: List<Transaction>): Set<HolderId> {
    val out = HashSet<HolderId>()
    for ([_, _, _, _, _, flows] in txns) {
        for ([_, _, source, destination] in flows) {
            if (source.namedByEntity()) out += source
            if (destination.namedByEntity()) out += destination
        }
    }
    return out
}

private fun Flow.isGapCorrection(): Boolean =
    (source as? HolderId.Source)?.kind == SourceKind.UNTRACKED_GAP ||
            (destination as? HolderId.Sink)?.kind == SinkKind.UNTRACKED_GAP

private fun MutableMap<LotId, HolderId>.rootedByTxn(txn: Transaction, lots: List<FlowLot>, keepCargoOn: Set<UUID>) {
    // Same-txn mint-through mob is not a home
    val passedThrough = txn.mintedStraightThrough()
    for ((flowIndex, lotId) in lots) {
        val flow = txn.flows.getOrNull(flowIndex) ?: continue
        // Transform walk already unmakes it and returns the ingredient
        if (flow.kind == FlowKind.TRANSFORM_OUT || flow.isGapCorrection()) continue
        rootedByFlow(lotId, flow.source, passedThrough, keepCargoOn)
    }
}

private suspend fun RollbackComposer.inheritBurns(byRoot: LinkedHashMap<LotId, HolderId>): List<HolderId> {
    val holders = host.ledger.currentHoldersOf(byRoot.keys)
    val parentOf = HashMap<LotId, LotId>()
    var frontier: Collection<LotId> = byRoot.keys.filter { holders[it] is HolderId.Sink }
    val seenLots = HashSet<LotId>()
    while (frontier.isNotEmpty()) {
        val into = host.ledger.edgesIntoAll(frontier.filter { seenLots.add(it) })
        val next = ArrayList<LotId>()
        for ([child, edges] in into) {
            val split = edges.filterIsInstance<LotEdge.Split>().firstOrNull() ?: continue
            parentOf[child] = split.parent
            if (split.parent !in seenLots) next += split.parent
        }
        frontier = next
    }
    byRoot.inheritMintedBurns(holders, parentOf)
    return holders.values.filter { it.namedByEntity() }
}
