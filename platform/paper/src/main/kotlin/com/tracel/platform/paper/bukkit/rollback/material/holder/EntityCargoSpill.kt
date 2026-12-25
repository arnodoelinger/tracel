package com.tracel.platform.paper.bukkit.rollback.material.holder

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.Spill
import com.tracel.platform.paper.bukkit.rollback.material.item.Moves
import com.tracel.platform.paper.bukkit.rollback.material.item.stackFor
import com.tracel.platform.paper.bukkit.rollback.material.item.stacksOf
import com.tracel.platform.paper.bukkit.rollback.material.spill.spillInRegion
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.features.rollback.MaterialRestorer
import kotlinx.coroutines.withContext
import org.bukkit.Location
import org.bukkit.World

internal fun MaterialRestorer.spillGives(
    holder: HolderId.Entity,
    deltas: Map<ItemKey, Long>,
    forms: Map<ItemKey, ByteArray>,
    world: World,
    at: HolderId.Block,
    sink: MutableCollection<Spill>,
) {
    val moves = Moves()
    for ([itemKey, delta] in deltas) {
        if (delta <= 0L) continue
        val template = stackFor(itemKey, 1, forms[itemKey]) ?: continue
        for (stack in stacksOf(delta, template)) moves.overflow += itemKey to stack
    }
    if (moves.overflow.isNotEmpty()) spillInRegion(
        holder,
        moves,
        world,
        Location(world, at.x + 0.5, at.y + 1.0, at.z + 0.5),
        sink
    )
}

internal suspend fun MaterialRestorer.spillForGoneHull(
    holder: HolderId.Entity,
    deltas: Map<ItemKey, Long>,
    forms: Map<ItemKey, ByteArray>,
    sink: MutableCollection<Spill>,
): Boolean {
    if (deltas.values.any { it <= 0L }) return false
    val here = whereabouts.lastKnown(holder.uuid) ?: return false
    val world = worldOf(here.world) ?: return false
    val at = HolderId.Block(here.world, here.x, here.y, here.z)
    withContext(schedulers.region(at)) { spillGives(holder, deltas, forms, world, at, sink) }
    return true
}
