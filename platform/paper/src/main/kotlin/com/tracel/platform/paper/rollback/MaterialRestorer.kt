package com.tracel.platform.paper.rollback

import com.tracel.engine.rollback.SharedSink
import com.tracel.engine.rollback.material.HolderRun
import com.tracel.engine.rollback.material.MaterialRestoration
import com.tracel.engine.rollback.material.MaterialWorld
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.worldId
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.*
import com.tracel.platform.paper.api.addon.preflightAddons
import com.tracel.platform.paper.bukkit.rollback.material.MaterialRun
import com.tracel.platform.paper.bukkit.rollback.material.apply.applyWear
import com.tracel.platform.paper.bukkit.rollback.material.census.findVanished
import com.tracel.platform.paper.bukkit.rollback.material.census.locateDestinations
import com.tracel.platform.paper.bukkit.rollback.material.holder.contentsOf
import com.tracel.platform.paper.bukkit.rollback.material.holder.spawnReturnedDrops
import com.tracel.platform.paper.bukkit.rollback.material.item.formsFor
import com.tracel.platform.paper.bukkit.rollback.material.spill.recordSpills
import com.tracel.platform.paper.bukkit.world.preflightWorlds
import com.tracel.platform.paper.services.TracelServices
import java.util.*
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

    override suspend fun contents(holders: Set<HolderId>): Map<HolderId, Map<ItemKey, Long>> = contentsOf(holders)

    override suspend fun forms(deltas: Map<HolderId, Map<ItemKey, Long>>): Map<ItemKey, ByteArray> = formsFor(deltas)

    override suspend fun record(spills: Collection<Spill>) {
        recordSpills(spills)
        services.listeners.groundWhereabouts.flush()
    }

    override fun begin(
        job: RollbackJobId,
        asOf: Long?,
        forms: Map<ItemKey, ByteArray>,
        gone: Set<HolderId>,
        census: EntityCensus,
        sink: SharedSink<Spill>,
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
        sink: SharedSink<Spill>,
    ): List<Pair<HolderId, ApplyResult>> = spawnReturnedDrops(drops, respawnAt, forms, sink)

    override suspend fun rewear(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long) = applyWear(ends, leaving, asOf)
}
