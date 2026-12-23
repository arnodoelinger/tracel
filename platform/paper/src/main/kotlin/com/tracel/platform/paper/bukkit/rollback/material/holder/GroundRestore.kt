package com.tracel.platform.paper.bukkit.rollback.material.holder

import com.tracel.annotations.Throttled
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.blockPos
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.ApplyResult
import com.tracel.model.rollback.ENTITY_GONE_AFTER_RESTORE
import com.tracel.model.rollback.ENTITY_GONE_AT_PLAN
import com.tracel.model.rollback.EntityCensus
import com.tracel.model.rollback.Spill
import com.tracel.model.world.BlockPos
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.rescueAll
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import com.tracel.platform.paper.bukkit.item.Experience
import com.tracel.platform.paper.bukkit.rollback.material.census.census
import com.tracel.platform.paper.bukkit.rollback.material.census.confirmGone
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.world.ownsChunkAt
import com.tracel.platform.paper.rollback.MaterialRestorer
import com.tracel.platform.paper.services.monitoring.ENTITY_WEIGHT
import com.tracel.platform.paper.services.monitoring.Throttle
import com.tracel.platform.paper.util.geometry.regionKey
import kotlinx.coroutines.*
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.ExperienceOrb
import org.bukkit.entity.Item

/**
 * A pile or an orb, what to change about it, and where it lies or lay.
 */
internal class Pile(val holder: HolderId.ItemEntity, val deltas: Map<ItemKey, Long>, val at: HolderId.Block)

/**
 * Restore ground items.
 */
internal suspend fun MaterialRestorer.restoreGroundItems(
    work: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
    gone: Set<HolderId>,
    census: EntityCensus,
    forms: Map<ItemKey, ByteArray> = emptyMap(),
    sink: MutableCollection<Spill>? = null,
    worn: WornStacks? = null,
): List<Pair<HolderId, ApplyResult>> {
    val out = ArrayList<Pair<HolderId, ApplyResult>>(work.size)
    val live = LinkedHashMap<HolderId.ItemEntity, Map<ItemKey, Long>>()
    val respawn = LinkedHashMap<HolderId.ItemEntity, Map<ItemKey, Long>>()
    for ([holder, deltas] in work) {
        val taking = deltas.values.all { it < 0L }
        val giving = deltas.values.all { it > 0L }
        when (holder) {
            in gone if taking -> out += holder to ENTITY_GONE_AT_PLAN
            in gone if giving -> respawn[holder] = deltas
            else -> live[holder] = deltas
        }
    }
    if (live.isEmpty() && respawn.isEmpty()) return out

    val found = ArrayList<Pile>(live.size)
    val missing = ArrayList<HolderId.ItemEntity>()
    val unknown = LinkedHashMap<HolderId.ItemEntity, Map<ItemKey, Long>>()
    for ([holder, deltas] in live) {
        val where = census.at[holder.uuid]
        when {
            where != null -> found += Pile(holder, deltas, where)
            holder.uuid in census.missing -> missing += holder
            else -> unknown[holder] = deltas
        }
    }
    if (unknown.isNotEmpty()) {
        val late = withContext(services.schedulers.global) { census(HashSet<HolderId>(unknown.keys), unknown) }
        for ([holder, deltas] in unknown) {
            val where = late.at[holder.uuid]
            if (where == null) missing += holder else found += Pile(holder, deltas, where)
        }
    }
    if (missing.isNotEmpty()) {
        val stillGone = confirmGone(missing.toSet())
        for (holder in missing.filter { it !in stillGone }) {
            val hint = services.listeners.groundWhereabouts.at(holder.uuid) ?: continue
            found += Pile(holder, live.getValue(holder), hint)
        }
        missing.retainAll(stillGone)
    }
    (val first, val second) = Pair(found, missing)
    for (holder in second) {
        val deltas = live[holder]
        if (deltas != null && deltas.values.all { it > 0L }) respawn[holder] = deltas
        else out += holder to ENTITY_GONE_AFTER_RESTORE
    }
    if (respawn.isNotEmpty() && sink != null) {
        out += spawnReturnedDrops(
            work = respawn,
            // Only an undo knows where a drop came from; a rollback goes by its last whereabouts
            respawnAt = emptyMap(),
            forms = forms,
            sink = sink,
        )
    } else {
        for (holder in respawn.keys) out += holder to ENTITY_GONE_AFTER_RESTORE
    }

    out += eachPile(first) { takeGroundItem(it.holder, it.deltas, worn) }
    return out
}

/**
 * Does [one] for each of [piles], every region at once.
 */
internal suspend fun MaterialRestorer.eachPile(
    piles: List<Pile>,
    one: (Pile) -> ApplyResult.Failed?,
): List<Pair<HolderId, ApplyResult>> = coroutineScope {
    piles.groupBy { it.at.regionKey() }.values.map { group ->
        async {
            val at = group.first().at
            pilesInTurns(BlockPos(at.world, at.x, at.y, at.z), group, one)
                ?: group.map { it.holder to inRegion { one(it) } }
        }
    }.awaitAll().flatten()
}

/**
 * One region's piles, a turn at a time; the ones in another region go there for a turn of their own.
 */
@Throttled
internal suspend fun MaterialRestorer.pilesInTurns(
    throttle: Throttle,
    world: World,
    piles: List<Pile>,
    one: (Pile) -> ApplyResult.Failed?,
): List<Pair<HolderId, ApplyResult>> = piles.map { pile ->
    val at = pile.at
    throttle.yieldIfSpent(ENTITY_WEIGHT)
    pile.holder to if (ownsChunkAt(world, at.x, at.z)) inRegion { one(pile) }
    else throttle.elsewhere(services.schedulers.region(at), at.x shr 4, at.z shr 4) { inRegion { one(pile) } }
}

/**
 * Whether it's in the region.
 */
internal suspend inline fun inRegion(work: suspend () -> ApplyResult.Failed?): ApplyResult =
    rescueAll({ moved -> ApplyResult.Failed(moved.messageOrName()) }) { work() ?: ApplyResult.Ok }

/**
 * Shrinks or removes a live ground item pile by [deltas]. A ground item can only ever be a single-key take.
 */
internal fun MaterialRestorer.takeGroundItem(
    holder: HolderId.ItemEntity,
    deltas: Map<ItemKey, Long>,
    worn: WornStacks? = null,
): ApplyResult.Failed? {
    val found = Bukkit.getEntity(holder.uuid)
    if (found is ExperienceOrb) return takeOrb(holder, found, deltas.values.single())
    val item = found as? Item ?: return ApplyResult.Failed("ground item no longer exists")
    val entry = deltas.entries.singleOrNull()
        ?: return ApplyResult.Failed("a ground item can only ever be a single-item-key Take source, got ${deltas.keys}")
    val [itemKey, delta] = entry
    if (delta >= 0) return ApplyResult.Failed("a ground item can only ever lose material during a rollback, got a gain")

    // Unknown material is not "out of reach"; don't let valueOf throw into the drift catch
    val material = runCatching { Material.valueOf(itemKey.material) }.getOrNull()
        ?: return ApplyResult.Failed("unknown material ${itemKey.material}")
    if (material != item.itemStack.type) return ApplyResult.Failed("ground item is no longer ${itemKey.material}")
    if (worn != null && WornStacks.wears(itemKey)) {
        worn.took(itemKey, item.itemStack.clone().apply { amount = minOf(amount.toLong(), -delta).toInt() })
    }

    val remaining = item.itemStack.amount + delta
    if (remaining > 0) {
        item.itemStack = item.itemStack.apply { amount = remaining.toInt() }
        return null
    }

    // Remember coords: undo must respawn this pile and the log never had a position
    services.listeners.groundWhereabouts.remember(item)
    services.listeners.selfManagedSpawns.forget(holder.uuid)
    services.listeners.selfManagedWorld.whileRestoring { item.remove() }

    // Short pile: pickup or merge. Silent success left the difference in two places
    return if (remaining == 0L) null else ApplyResult.Failed(
        "${itemKey.material} x${-remaining} was no longer on the ground",
        mapOf(itemKey to -remaining),
    )
}

private fun MaterialRestorer.takeOrb(holder: HolderId.ItemEntity, orb: ExperienceOrb, delta: Long): ApplyResult.Failed? {
    val remaining = orb.experience + delta
    if (remaining > 0) {
        orb.experience = remaining.toInt()
        return null
    }
    services.listeners.groundWhereabouts.remember(orb)
    services.listeners.selfManagedSpawns.forget(holder.uuid)
    services.listeners.selfManagedWorld.whileRestoring { orb.remove() }
    return if (remaining == 0L) null else ApplyResult.Failed("short", mapOf(Experience.KEY to -remaining))
}

internal fun HolderId.toBlockHolder(): HolderId.Block? = when (this) {
    is HolderId.Block -> this
    is HolderId.PlacedBlock -> HolderId.Block(world, x, y, z)
    else -> blockPos()?.let { (val world, val x, val y, val z) -> HolderId.Block(world, x, y, z) }
}
