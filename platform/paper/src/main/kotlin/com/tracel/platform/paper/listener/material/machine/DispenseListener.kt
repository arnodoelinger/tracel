package com.tracel.platform.paper.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.annotations.Unstable
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.HolderDelta
import com.tracel.model.holder.HolderId
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.item.isSpawnEgg
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.cell.DispenseCell
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.listener.support.redstone.RedstoneTrigger
import org.bukkit.Material
import org.bukkit.block.data.Directional
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockDispenseArmorEvent
import org.bukkit.event.block.BlockDispenseEvent

/**
 * Dispense listener.
 */
@Unstable
class DispenseListener(
    capture: EventCapture,
    private val redstoneTriggers: RedstoneTrigger,
    private val frozen: FreezeGuard,
) : TracelListener(capture) {
    @Observes(priority = Priority.HIGHEST) // A monitor cannot cancel
    fun holdWhileRestoring(event: BlockDispenseEvent) {
        frozen.cancelIfFrozen(event.block.toHolderId(), event)
    }

    @Observes
    fun onDispense(event: BlockDispenseEvent) {
        val item = event.item
        if (item.type.isAir || item.amount <= 0) return

        val block = event.block

        // CrafterCraftEvent already opened this eject's claim window
        if (block.type == Material.CRAFTER) return

        val dispenser = block.toHolderId()
        val itemKey = item.toItemKey()
        val quantity = item.amount.toLong()

        val by = redstoneTriggers.recentPressNear(block.world, block.x, block.y, block.z)
        val cause = if (by is HolderId.Player) CauseKind.PLAYER_ACTION
        else if (block.type == Material.DROPPER) CauseKind.DROPPER else CauseKind.DISPENSER
        redstoneTriggers.recordDispense(block.location, by ?: dispenser)

        val facing = (block.blockData as? Directional)?.facing
        if (by != null && facing != null && item.type.isSpawnEgg()) DispenseCell.fired(
            block.getRelative(
                facing
            ), by
        )

        // Straight onto a body
        val armor = event as? BlockDispenseArmorEvent
        if (armor != null) {
            val target = armor.targetEntity
            val wearer = if (target is Player) HolderId.Player(target.uniqueId) else HolderId.Entity(target.uniqueId)
            material.adjust(dispenser, itemKey, -quantity)
            material.adjust(wearer, itemKey, quantity)
            material.positioned(
                cause = cause,
                causedBy = by,
                at = block.location,
                deltas = listOf(
                    HolderDelta(dispenser, itemKey, -quantity),
                    HolderDelta(wearer, itemKey, quantity)
                ),
                mintShortfallAt = dispenser,
            )
            return
        }

        material.releasing(
            releases = listOf(
                BlockRelease(
                    holder = dispenser,
                    world = block.world, x = block.x, y = block.y, z = block.z,
                    contents = mapOf(itemKey to quantity),
                ),
            ),
            cause = cause,
            causedBy = by,
            at = block.toBlockPos(),
        )
    }
}
