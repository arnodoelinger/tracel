package com.tracel.platform.paper.bukkit.rollback.material.holder

import com.tracel.engine.common.io.attempt
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult
import com.tracel.engine.model.rollback.ENTITY_GONE_AFTER_RESTORE
import com.tracel.engine.model.rollback.ENTITY_GONE_AT_PLAN
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.rollback.Spill
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.rollback.material.census.census
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.world.loadEntities
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.cartridges.entity.MOUNT_CHEST
import com.tracel.platform.paper.rollback.MaterialRestorer
import com.tracel.platform.paper.util.geometry.regionKey
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withContext
import org.bukkit.inventory.ItemStack

internal val CHEST: ItemKey = ItemStack(MOUNT_CHEST).toItemKey()
internal val NO_HULL_FAILURE = ApplyResult.Failed("entity no longer exists")
internal val ELSEWHERE_FAILURE = ApplyResult.Failed("entity is in another region")

/**
 * One global lookup for entity cargo restore.
 */
internal suspend fun MaterialRestorer.restoreEntityCargo(
    work: Map<HolderId.Entity, Map<ItemKey, Long>>,
    forms: Map<ItemKey, ByteArray>,
    gone: Set<HolderId>,
    census: EntityCensus,
    sink: MutableCollection<Spill>,
    asOf: Long? = null,
    worn: WornStacks? = null,
): List<Pair<HolderId, ApplyResult>> {
    val out = ArrayList<Pair<HolderId, ApplyResult>>(work.size)
    val live = LinkedHashMap<HolderId.Entity, Map<ItemKey, Long>>()
    for ([holder, deltas] in work) {
        val taking = deltas.values.all { it < 0L }
        if (holder in gone && taking) out += holder to ENTITY_GONE_AT_PLAN
        else live[holder] = deltas
    }
    if (live.isEmpty()) return out

    data class Located(
        val holder: HolderId.Entity,
        val deltas: Map<ItemKey, Long>,
        val at: HolderId.Block,
        val needsTracker: Boolean,
    )

    val found = ArrayList<Located>(live.size)
    val missing = ArrayList<HolderId.Entity>()
    val unknown = LinkedHashMap<HolderId.Entity, Map<ItemKey, Long>>()
    for ([holder, deltas] in live) {
        val where = census.at[holder.uuid]
        when {
            where != null -> found += Located(holder, deltas, where, holder.uuid in census.trackerNeeded)
            holder.uuid in census.missing -> missing += holder
            else -> unknown[holder] = deltas
        }
    }
    // Census miss: one extra trip, not one per holder
    if (unknown.isNotEmpty()) {
        val late = withContext(schedulers.global) { census(HashSet<HolderId>(unknown.keys), unknown) }
        for ([holder, deltas] in unknown) {
            val where = late.at[holder.uuid]
            if (where == null) missing += holder
            else found += Located(holder, deltas, where, holder.uuid in late.trackerNeeded)
        }
    }
    (val first, val second) = Pair(found, missing)
    for (holder in second) {
        // What a gone hull was owed goes on the ground where it last stood; giving it to nothing loses it
        val spilled = live[holder]?.let { spillForGoneHull(holder, it, forms, sink) } ?: false
        out += holder to if (spilled) ApplyResult.Failed("the entity is gone; what it was owed lies on the ground where it last stood") else ENTITY_GONE_AFTER_RESTORE
    }
    val waitFor = first.firstOrNull { it.needsTracker }
    if (waitFor != null) awaitTicks(2)

    val grouped = first.groupBy { it.at.regionKey() }
    val applied = coroutineScope {
        grouped.values.map { group ->
            async {
                val at = group.first().at
                worldOf(at.world)?.let { world ->
                    attempt {
                        world.getChunkAtAsync(at.x shr 4, at.z shr 4).await()
                    }
                }
                withContext(schedulers.region(at)) {
                    val world = worldOf(at.world)
                    if (world != null) world.loadEntities(at.x shr 4, at.z shr 4)
                    group.map { (val holder, val deltas, val at1 = at) ->
                        holder to inRegion {
                            val failed = fillEntityCargo(holder, deltas, forms, sink, asOf, worn)
                            if (failed === NO_HULL_FAILURE && world != null) spillGives(
                                holder,
                                deltas,
                                forms,
                                world,
                                at1,
                                sink
                            )
                            failed
                        }
                    }
                }.map { [holder, result] ->
                    if (result !== ELSEWHERE_FAILURE) return@map holder to result
                    (val holder1 = holder, val deltas) = group.first { it.holder == holder }
                    holder to withContext(schedulers.entity(holder.uuid)) {
                        inRegion { fillEntityCargo(holder1, deltas, forms, sink, asOf, worn) }
                    }
                }
            }
        }.awaitAll().flatten()
    }
    out += applied
    return out
}
