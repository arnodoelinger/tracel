package com.tracel.platform.paper.listener.material.inventory

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.craft.PlayerCraft
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.item.lostRelativeTo
import com.tracel.engine.model.item.mergedWith
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.item.*
import com.tracel.platform.paper.bukkit.ledger.container
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.drop.CraftDrop
import com.tracel.platform.paper.listener.support.flow.isLedgeredHolder
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.Container
import org.bukkit.block.data.type.Crafter
import org.bukkit.entity.Player
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.inventory.CraftingInventory
import org.bukkit.inventory.meta.Damageable

/**
 * Craft listener.
 */
class CraftListener(
    capture: EventCapture,
    private val frozen: FreezeGuard,
    private val differ: SnapshotDiffer,
) : TracelListener(capture) {
    @Observes
    fun onCraft(event: CraftItemEvent) {
        val player = event.whoClicked as? Player ?: return
        if (!player.isLedgeredHolder()) return
        val playerHolder = HolderId.Player(player.uniqueId)
        val before = event.inventory.matrix.toItemTotals()

        // Recipe result name, now: a tick later it still exists but we need it to tell craft output from hopper / mob / off-hand gains
        val produced = runCatching { event.recipe.result.type.name }.getOrNull()
        val productDamage =
            event.currentItem?.takeIf { it.type.maxDurability > 0 }?.let { (it.itemMeta as? Damageable)?.damage }

        // Player holders have no coords; without the bench (or feet for 2 x 2) "scope:" never sees "a:craft"
        val where = event.inventory.location?.block?.toBlockPos() ?: player.toBlockPos()
        if (event.click == ClickType.DROP || event.click == ClickType.CONTROL_DROP) CraftDrop.expect(player.uniqueId)

        material.reads.craftOwed(player.uniqueId)
        later(player) {
            try {
                book(
                    player = player,
                    grid = event.inventory,
                    playerHolder = playerHolder,
                    before = before,
                    produced = produced,
                    where = where,
                    productDamage = productDamage
                )
            } finally {
                material.reads.craftBooked(player.uniqueId)
            }
        }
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
        val state = block.getState(false) as? Container ?: return
        val holder = block.toHolderId()
        val before = state.inventory.toItemTotals()
        val productKey = result.toItemKey()
        val productQty = result.amount.toLong()
        val at = block.toBlockPos()
        val epochMillis = System.currentTimeMillis()

        val into = crafterFront(block)?.let { front -> block.getRelative(front) }?.takeIf { it.container() != null }
            ?.toHolderId()
        if (into == null) {
            material.releasing(
                deed = Deed(CauseKind.CRAFT, at = at, millis = epochMillis),
                releases = listOf(
                    BlockRelease(
                        holder = holder,
                        world = block.world,
                        x = block.x,
                        y = block.y,
                        z = block.z,
                        contents = mapOf(productKey to productQty)
                    )
                ),
            )
        }

        later(block.location) {
            val after = (block.getState(false) as? Container)?.inventory?.toItemTotals().orEmpty()
            val consumed = before.lostRelativeTo(after)
            if (consumed.isEmpty()) return@later
            val ingredients = consumed.map { [key, qty] -> Ingredient(holder, key, Quantity(qty)) }
            val product = Product(holder, productKey, Quantity(productQty))
            material.craft(Deed(CauseKind.CRAFT, at = at, millis = epochMillis), ingredients, product, into)
        }
    }

    private fun book(
        player: Player,
        grid: CraftingInventory,
        playerHolder: HolderId.Player,
        before: Map<ItemKey, Long>,
        produced: String?,
        where: BlockPos,
        productDamage: Int?,
    ) {
        val thrown = CraftDrop.take(player.uniqueId)
        val matrix = grid.matrix.toItemTotals()
        val consumed = before.lostRelativeTo(matrix)
        if (consumed.isEmpty()) return

        // Grid is part of the player snapshot (cursor too)
        val totals = player.inventory.toItemTotals().mergedWith(matrix).withCursor(player)
        val ingredients = consumed.map { [key, qty] -> Ingredient(playerHolder, key, Quantity(qty)) }
        val craft = PlayerCraft(
            player = playerHolder,
            ingredients = ingredients,
            recipeMakes = produced,
            pockets = totals,
            // Diffed here, in click order: on the storage thread a second craft had already moved the snapshot on
            changes = differ.diffIfSeeded(playerHolder, totals),
            thrown = thrown,
            damage = productDamage,
        )
        material.craft(Deed(CauseKind.CRAFT, playerHolder, where), craft)
    }
}

private fun crafterFront(block: Block): BlockFace? {
    val data = block.blockData as? Crafter ?: return null
    return runCatching { BlockFace.valueOf(data.orientation.name.substringBefore('_')) }.getOrNull()
}
