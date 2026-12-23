package com.tracel.engine.rollback.composer

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.structure.StructurePlanner
import com.tracel.engine.rollback.structure.TilePlanner
import com.tracel.engine.rollback.survey.NO_MATERIAL
import com.tracel.engine.rollback.survey.awayFromAirToAir
import com.tracel.engine.rollback.survey.awayFromEntitiesGone
import com.tracel.engine.rollback.survey.censusCandidates
import com.tracel.engine.rollback.survey.planMaterial
import com.tracel.engine.rollback.survey.planTiles
import com.tracel.engine.rollback.survey.trailOf
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.CompositeRollbackPlan
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.parts
import com.tracel.model.rollback.placedHolder
import com.tracel.model.world.ActionKind
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.WorldChange
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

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

    // Imported history is read-only
    val importedBelow = host.foreign.importedBelow()

    val found = if (!structure) emptyList() else host.worldLog.entityEnds(wide)
    val foundTxns = if (!structure && !material) emptyList()
    else host.worldLog.queryTogether(host.log, wide, includeWorld = false).second

    // Nothing imported is the usual case, and then there is nothing to cut out of a few million rows
    val born = if (importedBelow <= 0L) found else found.filter { it.seq.raw >= importedBelow }
    val txns = if (importedBelow <= 0L) foundTxns else foundTxns.filter { it.seq.raw >= importedBelow }

    // The census is a region tick per entity's region. It needs only the transactions, so it runs while the structure
    // half is planned instead of after it.
    val census = if (!material || txns.isEmpty()) null else censusCandidates(txns).takeIf { it.isNotEmpty() }?.let {
        async { worldCensus.vanishedEntities(it) }
    }

    // Entity trails (e.g. snow golem layers outside the "scope:")
    val trail = trailOf(born, wide)
    val laid = if (trail == null) emptyList() else host.worldLog.entityEnds(trail).filter { it.seq.raw >= importedBelow }
    val entities = if (laid.isEmpty()) born else (born + laid).distinctBy { it.seq }

    // Structure first, then material
    val alive = StructurePlanner(host.rules).planEntities(entities, risen(entities, wide))

    // A filter that leaves something out leaves out what the world did next, too
    val planner = TilePlanner(
        rules = host.rules,
        hangingIn = alive.hangingIn,
        whole = !filter.leavesNothingOut(),
        importedBelow = importedBelow,
        region = filter.region,
        partnerOf = host::partnerOf,
    )
    val outcome = if (!structure) alive else alive.with(planTiles(planner, wide, trail))
    val create = outcome.create
    val destroy = outcome.destroy
    val imported = (found.size - born.size) + (foundTxns.size - txns.size) + planner.imported

    val keepCargoOn = alive.create.mapNotNullTo(HashSet()) { (it as? StructureStep.SpawnEntity)?.entity }
    val covered = if (!structure) null else Covered(Joined.of(create, destroy), host.liveHolders())
    (val plan, val target1 = target, val roots, val vanished, val witness, val placedAndUnreachable) = if (!material) NO_MATERIAL else planMaterial(txns, keepCargoOn, structure, covered, census)
    val target = target1.awayFromAirToAir(outcome.emptyToEmpty).awayFromEntitiesGone(outcome.bornAndGone)
    val taken = planner.taken
    for ((seq) in entities) taken += seq.raw
    for (txn in txns) taken += txn.seq.raw
    Planned(
        composite = CompositeRollbackPlan(create, plan, destroy),
        target = target,
        roots = roots,
        vanished = vanished,
        witness = witness,
        flushed = flushed,
        placedAndUnreachable = placedAndUnreachable,
        targetTimeMillis = filter.since,
        structural = structure,
        covered = covered,
        imported = imported,
        taken = taken,
        asItStood = filter.region?.takeIf { structure && imported == 0 && filter.leavesNothingOut() },
    )
}

private suspend fun RollbackComposer.risen(entities: List<WorldChange>, wide: LookupFilter): Set<UUID> {
    val standing = entities.any { it.action == ActionKind.ENTITY_CHANGE }
    if (!standing || wide.actions.isNotEmpty() && ActionKind.ENTITY_REMOVE !in wide.actions) return emptySet()
    val died = host.worldLog.entityEnds(wide.copy(actions = setOf(ActionKind.ENTITY_REMOVE)))
    return died.mapNotNullTo(HashSet()) { (it.subject as? ChangeSubject.Entity)?.entity }
}

private class Covered(private val steps: List<StructureStep>, private val live: Set<HolderId>) : AbstractSet<HolderId>() {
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

private fun LookupFilter.leavesNothingOut(): Boolean =
    holders.isEmpty() && excludedHolders.isEmpty() && materials.isEmpty() && blockMaterials.isEmpty() && match == null &&
            causes.isEmpty() && worldCauses.isNullOrEmpty() && excludedCauses.isEmpty() && actions.isEmpty() &&
            entityTypes.isEmpty() && excludedEntityTypes.isEmpty() && excludedActions.isEmpty() &&
            excludedMaterials.isEmpty() && excludedBlockMaterials.isEmpty() && excludedItemKeys.isEmpty() &&
            until == null && (world == null || world == region?.world)

private suspend fun RollbackComposer.flushedFully(): Boolean {
    val deadline = System.currentTimeMillis() + FULL_FLUSH_SECONDS * 1_000L
    while (!host.flushCapture()) {
        if (System.currentTimeMillis() >= deadline) return false
        delay(FLUSH_ROUND_PAUSE_MILLIS.milliseconds)
    }
    return true
}
