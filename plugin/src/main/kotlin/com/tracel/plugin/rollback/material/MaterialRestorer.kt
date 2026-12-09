package com.tracel.plugin.rollback.material

import com.tracel.engine.rollback.involution.plan.InvolutionStep
import com.tracel.engine.rollback.plan.RollbackPlan
import com.tracel.engine.rollback.plan.RollbackTarget
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.RollbackJobId
import com.tracel.plugin.bukkit.rollback.material.census.findVanished
import com.tracel.plugin.bukkit.rollback.material.census.locateDestinations
import com.tracel.plugin.bukkit.rollback.material.restoreDeltas
import com.tracel.plugin.rollback.material.census.EntityCensus
import com.tracel.plugin.rollback.result.outcome.PreflightResult
import com.tracel.plugin.rollback.result.outcome.Unreachable
import com.tracel.plugin.rollback.result.report.RestorationReport
import com.tracel.plugin.rollback.survey.WorldCensus
import com.tracel.plugin.services.TracelServices
import kotlinx.coroutines.CompletableDeferred
import java.util.*
import java.util.logging.Logger

/**
 * [MaterialHalf] wired to real `Bukkit` state — inventories, entity cargo, ground drops.
 */
class MaterialRestorer(internal val services: TracelServices) : MaterialHalf, WorldCensus {
    internal val logger = Logger.getLogger(MaterialRestorer::class.java.name)

    override suspend fun deltasFor(plan: RollbackPlan, target: RollbackTarget): Map<HolderId, Map<ItemKey, Long>> =
        planDeltas(plan, target)

    override fun deltasForUndo(steps: List<InvolutionStep>, noise: Set<LotId>): Map<HolderId, Map<ItemKey, Long>> =
        undoDeltas(steps, noise)

    override fun preflight(deltas: Map<HolderId, Map<ItemKey, Long>>): PreflightResult =
        preflightAddons(deltas).takeIf { it is Unreachable } ?: preflightWorlds(deltas)

    override suspend fun vanishedEntities(holders: Set<HolderId>): Set<HolderId> =
        findVanished(holders)

    override suspend fun locate(deltas: Map<HolderId, Map<ItemKey, Long>>, respawning: Set<UUID>): EntityCensus =
        locateDestinations(deltas, respawning)

    override suspend fun restore(
        deltas: Map<HolderId, Map<ItemKey, Long>>,
        job: RollbackJobId,
        knownGone: Set<HolderId>?,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
        census: EntityCensus,
        settled: CompletableDeferred<Set<HolderId>>?,
        asOf: Long?,
    ): RestorationReport = restoreDeltas(deltas, job, knownGone, respawnAt, census, settled, asOf)

    override suspend fun undoRestore(
        steps: List<InvolutionStep>,
        job: RollbackJobId,
        noise: Set<LotId>,
        asOf: Long?
    ): RestorationReport =
        restoreUndo(steps, job, noise, asOf)

    override suspend fun rewear(plan: RollbackPlan, target: RollbackTarget, job: RollbackJobId, asOf: Long) =
        rewearPlan(plan, target, job, asOf)

    override suspend fun rewearUndo(steps: List<InvolutionStep>, asOf: Long) = rewearSteps(steps, asOf)

    override suspend fun respawnReturnedDrops(
        steps: List<InvolutionStep>,
        job: RollbackJobId,
        hullAt: Map<UUID, HolderId>,
        shortfall: Map<ItemKey, Long>,
    ): RestorationReport = respawnDrops(steps, job, hullAt, shortfall)
}
