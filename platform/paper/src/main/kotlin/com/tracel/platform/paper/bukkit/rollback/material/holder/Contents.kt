package com.tracel.platform.paper.bukkit.rollback.material.holder

import com.tracel.engine.common.io.awaitOrNull
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.blockPos
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import com.tracel.platform.paper.bukkit.item.Experience
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.ledger.entity.cargoStacks
import com.tracel.platform.paper.bukkit.world.loadEntities
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.features.rollback.MaterialRestorer
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.bukkit.Bukkit
import org.bukkit.block.Chest
import org.bukkit.block.TileState
import org.bukkit.entity.ExperienceOrb
import org.bukkit.entity.Item
import org.bukkit.inventory.InventoryHolder
import java.util.*

/**
 * What the containers, the piles and the entities among [holders] have in them,
 * where they are still there.
 */
internal suspend fun MaterialRestorer.contentsOf(holders: Set<HolderId>): Map<HolderId, Map<ItemKey, Long>> = coroutineScope {
    lookForPiles(holders)
    holders.map { holder ->
        async {
            val held = when (holder) {
                is HolderId.Block -> insideOf(holder)
                is HolderId.ItemEntity -> insideOf(holder.uuid, groundWhereabouts.at(holder.uuid))
                is HolderId.Entity -> insideOf(holder.uuid, whereabouts.at(holder.uuid))
                else -> null
            }
            held?.let { holder to it }
        }
    }.awaitAll().filterNotNull().toMap()
}

/**
 * A pile is remembered when it goes, not while it lies there. After a restart that
 * leaves only looking for it, around the blocks its items came from.
 */
private suspend fun MaterialRestorer.lookForPiles(holders: Set<HolderId>) {
    val whereabouts = groundWhereabouts
    val lost = holders.filterIsInstance<HolderId.ItemEntity>().filter { whereabouts.at(it.uuid) == null }.mapTo(HashSet()) { it.uuid }
    if (lost.isEmpty()) return
    val chunks = HashSet<Triple<WorldId, Int, Int>>()
    for (holder in holders) {
        (val world, val x, val z) = holder.blockPos() ?: continue
        for (cx in (x shr 4) - 1..(x shr 4) + 1) for (cz in (z shr 4) - 1..(z shr 4) + 1) chunks += Triple(world, cx, cz)
    }
    for ([id, cx, cz] in chunks) {
        val world = worldOf(id) ?: continue
        world.getChunkAtAsync(cx, cz).awaitOrNull()
        withContext(schedulers.region(HolderId.Block(id, cx shl 4, 0, cz shl 4))) {
            world.loadEntities(cx, cz)
            for (entity in world.getChunkAt(cx, cz).entities) if (entity.uniqueId in lost) whereabouts.remember(entity)
        }
    }
}

private suspend fun MaterialRestorer.insideOf(holder: HolderId.Block): Map<ItemKey, Long>? =
    withContext(schedulers.region(holder)) {
        val state = worldOf(holder.world)?.getBlockAt(holder.x, holder.y, holder.z)?.getState(false) as? TileState
        ((state as? Chest)?.blockInventory ?: (state as? InventoryHolder)?.inventory)?.toItemTotals()
    }

private suspend fun MaterialRestorer.insideOf(uuid: UUID, at: HolderId.Block?): Map<ItemKey, Long>? {
    if (at == null) return null
    val world = worldOf(at.world) ?: return null
    world.getChunkAtAsync(at.x shr 4, at.z shr 4).awaitOrNull()
    return withContext(schedulers.region(at)) {
        world.loadEntities(at.x shr 4, at.z shr 4)
        when (val entity = Bukkit.getEntity(uuid)) {
            null -> null
            is Item -> listOf(entity.itemStack).toItemTotals()
            is ExperienceOrb -> mapOf(Experience.KEY to entity.experience.toLong())
            else -> entity.cargoStacks().toItemTotals()
        }
    }
}
