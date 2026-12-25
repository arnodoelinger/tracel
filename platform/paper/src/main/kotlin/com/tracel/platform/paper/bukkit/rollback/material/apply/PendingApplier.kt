package com.tracel.platform.paper.bukkit.rollback.material.apply

import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.RestorationReport
import com.tracel.engine.model.rollback.Spill
import com.tracel.platform.paper.bukkit.item.Experience
import com.tracel.platform.paper.bukkit.item.heldTotals
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.rollback.material.holder.shiftExperience
import com.tracel.platform.paper.bukkit.rollback.material.holder.takeFromCursor
import com.tracel.platform.paper.bukkit.rollback.material.holder.takeFromGrid
import com.tracel.platform.paper.bukkit.rollback.material.holder.takeFromMenu
import com.tracel.platform.paper.bukkit.rollback.material.item.Moves
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.rollback.material.item.applyDelta
import com.tracel.platform.paper.bukkit.rollback.material.item.formsFor
import com.tracel.platform.paper.bukkit.rollback.material.spill.recordSpills
import com.tracel.platform.paper.bukkit.rollback.material.spill.spillInRegion
import com.tracel.platform.paper.features.rollback.MaterialRestorer
import kotlinx.coroutines.withContext
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.logging.Level

/**
 * Hands a player whatever was queued for them while they were offline.
 *
 * Claims the queue before touching the inventory, so a failed write can
 * requeue instead of losing the claim.
 */
suspend fun MaterialRestorer.applyPending(player: Player): RestorationReport {
    val queue = deliveries
    val items = queue.claim(player.uniqueId)
    if (items.claimed.isEmpty()) return RestorationReport(emptyMap())

    val owed = items.owed
    if (owed.isEmpty()) return RestorationReport(emptyMap())

    val forms = formsFor(mapOf(HolderId.Player(player.uniqueId) to owed.associate { (val itemKey, val delta) -> itemKey to delta }))

    val holder = HolderId.Player(player.uniqueId)
    val sink = ConcurrentLinkedQueue<Spill>()
    val report = rescueAll({ failure ->
        queue.requeue(player.uniqueId, items)
        logger.log(Level.WARNING, "Queued material for $holder could not be delivered (${failure.messageOrName()}). It was queued again.", failure)
        RestorationReport(mapOf(holder to (failure.messageOrName())))
    }) {
        withContext(schedulers.entity(player.uniqueId)) {
            // Already claimed
            if (!player.isOnline) {
                queue.requeue(player.uniqueId, items)
                return@withContext RestorationReport(emptyMap())
            }
            val moves = Moves()
            val enderMoves = Moves()
            val worn = wornStacks(player, items.wear)
            for ([_, itemKey, delta, _, stash] in owed.sortedBy { it.delta > 0L }) {
                if (Experience.isExperience(itemKey)) {
                    player.shiftExperience(delta, moves)
                } else if (stash) {
                    applyDelta(itemKey, delta, forms[itemKey], enderMoves, player.enderChest, worn = worn)
                } else {
                    applyDelta(itemKey, delta, forms[itemKey], moves, player.inventory, worn = worn)
                }
            }
            // Full inventory on login is ordinary: spill it all
            val at = player.location
            takeFromCursor(player, moves)
            takeFromGrid(player, moves)
            takeFromMenu(player, moves)
            spillInRegion(holder, moves, at.world, at, sink)
            differ.rebaseline(holder, player.heldTotals())
            if (owed.any { it.stash }) {
                val ender = HolderId.PlayerStash(player.uniqueId)
                spillInRegion(ender, enderMoves, at.world, at, sink)
                differ.rebaseline(ender, player.enderChest.toItemTotals())
            }

            val reason = listOfNotNull(moves.reason, enderMoves.reason).joinToString("; ").ifEmpty { null }
            if (reason == null) {
                RestorationReport(emptyMap(), emptyMap(), sink.size)
            } else {
                logger.log(Level.WARNING, "Delivering queued material to $holder was incomplete ($reason).")
                RestorationReport(mapOf(holder to reason), emptyMap(), sink.size)
            }
        }
    }
    recordSpills(sink)
    queue.rewearDelivered(player.uniqueId, player.name, items)
    return report
}

private fun MaterialRestorer.wornStacks(player: Player, wear: Map<ItemKey, List<ByteArray>>): WornStacks? {
    if (wear.isEmpty()) return null
    val worn = WornStacks()
    for ([itemKey, kept] in wear) {
        for (bytes in kept) {
            try {
                worn.took(itemKey, ItemStack.deserializeBytes(bytes))
            } catch (failure: Exception) {
                logger.log(Level.WARNING, "A worn ${itemKey.material} kept for ${player.name} could not be read back (${failure.messageOrName()}). It comes back new.", failure)
            }
        }
    }
    return worn
}
