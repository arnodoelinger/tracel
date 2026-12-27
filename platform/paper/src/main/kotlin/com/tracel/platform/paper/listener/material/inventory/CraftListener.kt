package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.items.HandCapture
import com.tracel.platform.common.capture.items.MachineCapture
import com.tracel.platform.game.blame.signalledBy
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.session.cancelIfFrozen
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.block.container
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.block.toHolderId
import com.tracel.platform.paper.server.entity.toBlockPos
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.items.*
import com.tracel.platform.paper.server.items.goods
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.type.Crafter
import org.bukkit.entity.Player
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.inventory.meta.Damageable

/**
 * Craft listener.
 */
class CraftListener(
    capture: EventCapture,
    private val hands: HandCapture,
    private val machines: MachineCapture,
    private val frozen: FreezeGuard,
) : TracelListener(capture) {
    @Observes
    fun onCraft(event: CraftItemEvent) {
        val player = event.whoClicked as? Player ?: return
        val grid = event.inventory
        hands.crafting(
            player = player.pockets(),
            grid = { grid.matrix.asIterable().toItemTotals() },
            // Recipe result name, now: a tick later it still exists but we need it to tell craft output from hopper / mob / off-hand gains
            product = runCatching { event.recipe.result.type.name }.getOrNull(),
            // Player holders have no coords; without the bench (or feet for 2 x 2) "scope:" never sees "a:craft"
            at = grid.location?.block?.toBlockPos() ?: player.toBlockPos(),
            thrown = event.click == ClickType.DROP || event.click == ClickType.CONTROL_DROP,
            damage = event.currentItem?.takeIf { it.type.maxDurability > 0 }?.let { (it.itemMeta as? Damageable)?.damage },
        )
    }

    /**
     * Auto-crafter.
     *
     * No [CraftItemEvent]. Record into the crafter; claim window for the eject;
     * hopper move stands if unclaimed.
     */
    @Observes(priority = Priority.HIGHEST)
    fun holdCrafterWhileRestoring(event: CrafterCraftEvent) {
        frozen.cancelIfFrozen(event.block.toHolderId(), event)
    }

    @Observes
    fun onCrafter(event: CrafterCraftEvent) {
        val result = event.result
        if (result.type.isAir || result.amount <= 0) return
        val block = event.block
        machines.crafted(
            at = block.toBlockPos(),
            stock = block.stock(),
            product = result.goods(),
            into = crafterFront(block)?.let(block::getRelative)?.takeIf { it.container() != null }?.toHolderId(),
            by = block.world.handle.signalledBy(block.at),
        )
    }
}

private fun crafterFront(block: Block): BlockFace? {
    val data = block.blockData as? Crafter ?: return null
    return runCatching { BlockFace.valueOf(data.orientation.name.substringBefore('_')) }.getOrNull()
}
