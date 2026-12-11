package com.tracel.engine.rollback.composer

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.structure.CompositeRollbackPlan
import com.tracel.engine.rollback.structure.StructurePlanner
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.world.ActionKind
import com.tracel.model.world.WorldChange
import com.tracel.engine.rollback.result.outcome.Planned
import com.tracel.engine.rollback.survey.NO_MATERIAL
import com.tracel.engine.rollback.survey.censusCandidates
import com.tracel.engine.rollback.survey.planMaterial
import com.tracel.engine.rollback.survey.rooting.awayFromAirToAir
import com.tracel.engine.rollback.survey.rooting.awayFromEntitiesGone
import com.tracel.engine.rollback.survey.withStructuralPartners
import com.tracel.engine.rollback.survey.withTrails
import com.tracel.platform.geometry.chunkKey
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds

public const val FULL_FLUSH_SECONDS: Int = 60

private const val FLUSH_ROUND_PAUSE_MILLIS = 50L

/**
 * Compose a plan.
 *
 * Newest-first linkage, older overwrite: earliest in-window source is home.
 */
public suspend fun RollbackComposer.planRollback(
    filter: LookupFilter,
    structure: Boolean,
    material: Boolean,
): Planned = coroutineScope {
    val wide = filter.copy(
        limit = Int.MAX_VALUE,
        offset = 0,
        excludedCauses = buildSet {
            addAll(filter.excludedCauses)
            add(CauseKind.ROLLBACK)
            add(CauseKind.INVOLUTION)
        },
    )

    val flushed = flushedFully()

    val [matchedChanges, matchedTxns] = if (!structure && !material) {
        emptyList<WorldChange>() to emptyList()
    } else {
        host.worldLog.queryTogether(
            host.log,
            wide,
            includeWorld = structure,
            structureEnds = structure,
        )
    }

    // Imported history is read-only
    val importedBelow = host.foreign.importedBelow()

    // Nothing imported is the usual case, and then there is nothing to cut out of a few million rows
    val [changes, txns, imported] = if (importedBelow <= 0L) Triple(matchedChanges, matchedTxns, 0) else {
        val keptChanges = matchedChanges.filter { it.seq.raw >= importedBelow }
        val keptTxns = matchedTxns.filter { it.seq.raw >= importedBelow }
        Triple(
            keptChanges, keptTxns,
            (matchedChanges.size - keptChanges.size) + (matchedTxns.size - keptTxns.size),
        )
    }

    // The census is a region tick per entity's region. It needs only the transactions, so it runs while the structure
    // half is planned instead of after it.
    val census = if (!material || txns.isEmpty()) null else censusCandidates(txns).takeIf { it.isNotEmpty() }?.let {
        async { worldCensus.vanishedEntities(it) }
    }

    // Partner cells: double containers, beds, doors and the like, other shit are two coords; "scope:" can land between
    // them and plan left-half only. Same filter, one extra cell.
    val partnered = if (!structure || changes.isEmpty()) changes else {
        withStructuralPartners(changes, wide)
    }

    // Entity trails (snow golem layers outside the "scope:").
    // A click left the block as it was; planning it would put that block back over whatever stands there now.
    val paired = (if (!structure || partnered.isEmpty()) partnered else withTrails(partnered, wide))
        .filterNot { (val seq, val action) -> action == ActionKind.BLOCK_CLICK || seq.raw < importedBelow }

    val everyChangeRead = if (!structure || changes.isEmpty()) null else async {
        host.worldLog.query(wide)
    }

    // Structure first, then material
    val outcome = if (!structure) null else StructurePlanner(host.rules).planAll(paired)
    val create = outcome?.create?.inPlaceOrder() ?: emptyList()
    val destroy = outcome?.destroy?.inPlaceOrder() ?: emptyList()
    val keepCargoOn = create.mapNotNullTo(HashSet()) { (it as? StructureStep.SpawnEntity)?.entity }
    val covered = if (!structure) null else placedCovered(create + destroy) + host.liveHolders()
    (val plan, val target1 = target, val roots, val vanished, val witness, val placedAndUnreachable) = if (!material) NO_MATERIAL else planMaterial(txns, keepCargoOn, structure, covered, census)
    val vanishedCells = outcome?.emptyToEmpty ?: emptySet()
    val bornAndGone = outcome?.bornAndGone ?: emptySet()
    val target = target1.awayFromAirToAir(vanishedCells).awayFromEntitiesGone(bornAndGone)
    val everyChange = everyChangeRead?.await().orEmpty()
    val taken = HashSet<Long>(paired.size + txns.size).also { seqs ->
        for ((seq) in paired) seqs += seq.raw
        for (txn in txns) seqs += txn.seq.raw
        for ((val seq, val action) in everyChange) if (seq.raw >= importedBelow && action != ActionKind.BLOCK_CLICK) seqs += seq.raw
    }.toLongArray()
    Planned(
        CompositeRollbackPlan(create, plan, destroy),
        target,
        roots,
        vanished,
        witness,
        flushed,
        placedAndUnreachable,
        filter.since,
        structure,
        covered,
        imported = imported,
        taken = taken,
        asItStood = filter.region?.takeIf { structure && imported == 0 && filter.leavesNothingOut() },
    )
}

/**
 * Block steps in the order they sit in the world.
 */
public fun List<StructureStep>.inPlaceOrder(): List<StructureStep> {
    if (size < 2) return this
    val byWorld = LinkedHashMap<Any, HashMap<Long, ArrayList<StructureStep.SetBlock>>>()
    val others = ArrayList<StructureStep>()
    for (step in this) {
        if (step !is StructureStep.SetBlock) {
            others += step
            continue
        }
        byWorld.getOrPut(step.at.world) { HashMap() }.getOrPut(chunkKey(step.at.x, step.at.z)) { ArrayList() } += step
    }
    val out = ArrayList<StructureStep>(size)
    for (chunks in byWorld.values) {
        val keys = chunks.keys.toLongArray().also { it.sort() }
        for (key in keys) {
            val inChunk = chunks.getValue(key)
            inChunk.sortBy { (it.at.y shl 8) or ((it.at.z and 15) shl 4) or (it.at.x and 15) }
            out += inChunk
        }
    }
    out += others
    return out
}

private fun LookupFilter.leavesNothingOut(): Boolean =
    holders.isEmpty() && excludedHolders.isEmpty() && material == null && blockMaterials.isEmpty() &&
            causes.isEmpty() && worldCauses.isNullOrEmpty() && excludedCauses.isEmpty() && actions.isEmpty() &&
            until == null && (world == null || world == region?.world)

private suspend fun RollbackComposer.flushedFully(): Boolean {
    val deadline = System.currentTimeMillis() + FULL_FLUSH_SECONDS * 1_000L
    while (!host.flushCapture()) {
        if (System.currentTimeMillis() >= deadline) return false
        delay(FLUSH_ROUND_PAUSE_MILLIS.milliseconds)
    }
    return true
}

private fun placedCovered(steps: List<StructureStep>): Set<HolderId> {
    val out = HashSet<HolderId>(steps.size)
    for (step in steps) {
        out += when (step) {
            is StructureStep.SetBlock -> HolderId.PlacedBlock(step.at.world, step.at.x, step.at.y, step.at.z)
            is StructureStep.RemoveEntity -> HolderId.PlacedEntity(step.entity)
            is StructureStep.SpawnEntity -> HolderId.PlacedEntity(step.entity)
        }
    }
    return out
}
