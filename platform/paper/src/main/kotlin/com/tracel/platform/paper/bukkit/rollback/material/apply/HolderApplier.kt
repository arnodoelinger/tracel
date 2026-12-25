package com.tracel.platform.paper.bukkit.rollback.material.apply

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.Spill
import com.tracel.platform.paper.bukkit.rollback.material.holder.*
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.features.rollback.MaterialRestorer
import com.tracel.platform.paper.listener.support.entity.LiveProjectile
import kotlinx.coroutines.withContext
import org.bukkit.Bukkit
import org.bukkit.entity.Projectile

/**
 * Routes one holder's move to the restore logic for its kind.
 */
internal suspend fun MaterialRestorer.applyHolder(
    holder: HolderId,
    deltas: Map<ItemKey, Long>,
    forms: Map<ItemKey, ByteArray>,
    job: RollbackJobId,
    sink: MutableCollection<Spill>,
    asOf: Long? = null,
    worn: WornStacks? = null,
): ApplyResult = when (holder) {
    is HolderId.Player -> applyToPlayer(holder, deltas, forms, job, sink, worn)
    is HolderId.PlayerStash -> applyToEnderChest(holder, deltas, forms, job, sink, worn)
    is HolderId.Block -> applyToContainer(holder, deltas, forms, sink, asOf, worn) ?: ApplyResult.Ok

    is HolderId.ItemEntity -> takeGroundItem(holder, deltas, worn) ?: ApplyResult.Ok

    is HolderId.PlacedEntity -> takeProjectile(holder, deltas)?.let(ApplyResult::Failed) ?: ApplyResult.Ok
    is HolderId.PlacedBlock -> ApplyResult.Ok
    is HolderId.Entity -> fillEntityCargo(holder, deltas, forms, sink, asOf, worn) ?: ApplyResult.Ok

    is HolderId.Custom -> applyToCustom(holder, deltas, forms, sink)

    is HolderId.Source, is HolderId.Sink, is HolderId.Escrow, is HolderId.Plugin -> ApplyResult.Ok
}

private suspend fun MaterialRestorer.takeProjectile(
    holder: HolderId.PlacedEntity,
    deltas: Map<ItemKey, Long>
): String? {
    if (holder.uuid !in LiveProjectile || deltas.values.any { it > 0L }) return null
    return withContext(schedulers.entity(holder.uuid)) {
        val projectile =
            Bukkit.getEntity(holder.uuid) as? Projectile ?: return@withContext "the projectile is no longer there"
        LiveProjectile.remove(holder.uuid)
        selfManagedWorld.whileRestoring { projectile.remove() }
        null
    }
}
