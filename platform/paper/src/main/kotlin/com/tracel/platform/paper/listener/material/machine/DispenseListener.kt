package com.tracel.platform.paper.listener.material.machine

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.items.MachineCapture
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.goods
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.session.cancelIfFrozen
import com.tracel.platform.paper.listener.support.recordDispense
import org.bukkit.Material
import org.bukkit.block.data.Directional
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockDispenseArmorEvent
import org.bukkit.event.block.BlockDispenseEvent

/**
 * Dispense listener.
 */
class DispenseListener(
    capture: EventCapture,
    private val machines: MachineCapture,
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
        val at = block.toBlockPos()
        val by = redstoneTriggers.recentPressNear(at) ?: dispenser
        redstoneTriggers.recordDispense(block.location, by)
        val facing = (block.blockData as? Directional)?.facing
        if (facing != null) DispenseCell.fired(block.getRelative(facing).toBlockPos(), by)

        // Straight onto a body
        val target = (event as? BlockDispenseArmorEvent)?.targetEntity
        machines.dispensed(
            at = at,
            goods = item.goods(),
            dropper = block.type == Material.DROPPER,
            wearer = target?.let { if (it is Player) HolderId.Player(it.uniqueId) else HolderId.Entity(it.uniqueId) },
        )
    }
}
