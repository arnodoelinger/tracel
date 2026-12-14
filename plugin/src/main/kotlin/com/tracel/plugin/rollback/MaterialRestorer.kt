package com.tracel.plugin.rollback

import com.tracel.engine.rollback.material.ApplyResult
import com.tracel.engine.rollback.material.HolderRun
import com.tracel.engine.rollback.material.MaterialWorld
import com.tracel.engine.rollback.material.WearEnd
import com.tracel.engine.rollback.material.census.EntityCensus
import com.tracel.engine.rollback.material.spill.Spill
import com.tracel.engine.rollback.material.spill.SpillSink
import com.tracel.engine.rollback.result.outcome.PreflightCheck
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.RollbackJobId
import com.tracel.plugin.api.addon.preflightAddons
import com.tracel.plugin.bukkit.rollback.material.MaterialRun
import com.tracel.plugin.bukkit.world.preflightWorlds
import com.tracel.model.holder.worldId
import com.tracel.plugin.bukkit.rollback.material.apply.applyWear
import com.tracel.plugin.bukkit.rollback.material.census.findVanished
import com.tracel.plugin.bukkit.rollback.material.census.locateDestinations
import com.tracel.plugin.bukkit.rollback.material.holder.spawnReturnedDrops
import com.tracel.plugin.bukkit.rollback.material.item.formsFor
import com.tracel.plugin.bukkit.rollback.material.spill.recordSpills
import com.tracel.plugin.services.TracelServices
import com.tracel.engine.rollback.material.MaterialRestoration
import java.util.UUID
import java.util.logging.Logger

/**
 * Inventories, entities that carry cargo, drops on the ground.
 *
 * Who gives, who takes and in what order is decided in [MaterialRestoration]. The same
 * for undo, and for wear on tools.
 */
class MaterialRestorer(internal val services: TracelServices) : MaterialWorld {
    internal val logger = Logger.getLogger(MaterialRestorer::class.java.name)

    override val ledger get() = services.storage.ledger

    override val unit get() = services.storage.unit

    override val preflights = listOf(PreflightCheck(::preflightAddons), PreflightCheck { preflightWorlds(it.keys.asSequence().mapNotNull(HolderId::worldId)) })

    override suspend fun vanished(holders: Set<HolderId>): Set<HolderId> = findVanished(holders)

    override suspend fun locate(deltas: Map<HolderId, Map<ItemKey, Long>>, respawning: Set<UUID>): EntityCensus =
        locateDestinations(deltas, respawning)

    override suspend fun forms(deltas: Map<HolderId, Map<ItemKey, Long>>): Map<ItemKey, ByteArray> = formsFor(deltas)

    override suspend fun record(spills: Collection<Spill>) = recordSpills(spills)

    override fun begin(
        job: RollbackJobId,
        asOf: Long?,
        forms: Map<ItemKey, ByteArray>,
        gone: Set<HolderId>,
        census: EntityCensus,
        sink: SpillSink,
    ): HolderRun = MaterialRun(
        restorer = this,
        job = job,
        asOf = asOf,
        forms = forms,
        gone = gone,
        census = census,
        sink = sink,
    )

    override suspend fun respawn(
        drops: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
        forms: Map<ItemKey, ByteArray>,
        sink: SpillSink,
    ): List<Pair<HolderId, ApplyResult>> = spawnReturnedDrops(drops, respawnAt, forms, sink)

    override suspend fun rewear(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long) = applyWear(ends, leaving, asOf)
}
