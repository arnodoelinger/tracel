package com.tracel.platform.paper.bukkit.rollback.material.holder

import com.tracel.annotations.Unstable
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.ApplyResult
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.Spill
import com.tracel.platform.paper.bukkit.item.Experience
import com.tracel.platform.paper.bukkit.item.heldTotals
import com.tracel.platform.paper.bukkit.rollback.material.apply.applyPending
import com.tracel.platform.paper.bukkit.rollback.material.item.Moves
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.rollback.material.item.applyDelta
import com.tracel.platform.paper.bukkit.rollback.material.spill.spillInRegion
import com.tracel.platform.paper.bukkit.world.playerOf
import com.tracel.platform.paper.rollback.MaterialRestorer
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bukkit.Bukkit
import java.util.*

@Unstable
internal const val STORAGE_SLOTS = 36

/**
 * Online: apply inventory. Offline: pending queue.
 */
internal suspend fun MaterialRestorer.applyToPlayer(
    holder: HolderId.Player,
    deltas: Map<ItemKey, Long>,
    forms: Map<ItemKey, ByteArray>,
    job: RollbackJobId,
    sink: MutableCollection<Spill>,
    worn: WornStacks? = null,
): ApplyResult =
    withContext(services.schedulers.entity(holder.uuid)) {
        val player = playerOf(holder.uuid)
        if (player != null && player.isDead && deltas.values.all { it < 0L }) {
            return@withContext ApplyResult.Failed("player is dead: what they carried is on the ground, so nothing was taken")
        }
        if (player == null || player.isDead) {
            val kept = HashMap<ItemKey, MutableList<ByteArray>>()
            if (worn != null) {
                for ([itemKey, delta] in deltas) {
                    if (delta <= 0L || !WornStacks.wears(itemKey)) continue
                    var left = delta
                    while (left > 0L) {
                        val real = worn.next(itemKey) ?: break
                        kept.getOrPut(itemKey, ::ArrayList) += real.serializeAsBytes()
                        left -= real.amount
                    }
                }
            }
            services.atomically {
                services.storage.pendingWear.keepAll(holder.uuid, kept)
                services.storage.pendingDeliveries.enqueueAll(holder.uuid, deltas, job, System.currentTimeMillis())
            }
            deliverIfBack(holder.uuid)
            return@withContext ApplyResult.Queued("player is offline - ${deltas.size} item key(s) queued for delivery on next login")
        }
        val moves = Moves()
        for ([itemKey, delta] in deltas) {
            if (Experience.isExperience(itemKey)) player.shiftExperience(delta, moves)
            else applyDelta(itemKey, delta, forms[itemKey], moves, player.inventory, worn = worn)
        }
        takeFromCursor(player, moves)
        takeFromGrid(player, moves)
        takeFromMenu(player, moves)
        wearGiven(player, deltas)
        val at = player.location
        spillInRegion(holder, moves, at.world, at, sink)
        services.capturing.differ.rebaseline(holder, player.heldTotals())
        moves.failure() ?: ApplyResult.Ok
    }

internal fun MaterialRestorer.deliverIfBack(uuid: UUID) {
    val player = Bukkit.getPlayer(uuid) ?: return
    if (!player.isOnline || player.isDead) return
    services.scope.launch { applyPending(player) }
}
