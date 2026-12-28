package com.tracel.platform.mod.watch

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.game.cell
import com.tracel.platform.game.item.BlockStock
import com.tracel.platform.game.item.at
import com.tracel.platform.game.item.holder
import com.tracel.platform.game.item.level
import com.tracel.platform.game.item.material
import com.tracel.platform.game.item.shows
import com.tracel.platform.game.item.stockFor
import com.tracel.platform.game.item.toItemKey
import com.tracel.platform.game.item.totals
import com.tracel.platform.mod.mixin.access.CraftingMenuAccess
import com.tracel.platform.mod.mixin.access.ResultSlotAccess
import com.tracel.platform.mod.server.items.*
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.MenuProvider
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.AnvilMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.EnchantmentMenu
import net.minecraft.world.inventory.ResultSlot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.JukeboxBlockEntity
import net.minecraft.world.level.block.entity.LecternBlockEntity
import java.util.function.Supplier

/**
 * Where the mixins report to about what players hold, wear and look into.
 */
internal object HandWatch {
    // What a menu under way is of
    private var opening: BlockEntity? = null

    /**
     * [player] did something that may have changed what they hold.
     */
    @JvmStatic
    fun changed(player: Entity): Unit = changed(player, CauseKind.PLAYER_ACTION)

    @JvmStatic
    fun ate(player: Entity): Unit = changed(player, CauseKind.EAT)

    @JvmStatic
    fun saved(player: Entity): Unit = changed(player, CauseKind.TOTEM)

    /**
     * [work] opens the menu of [provider].
     */
    @JvmStatic
    fun <T> opening(provider: MenuProvider?, work: Supplier<T>): T {
        val before = opening
        opening = provider as? BlockEntity
        try {
            return work.get()
        } finally {
            opening = before
        }
    }

    /**
     * [player] looks into [menu] from now on.
     */
    @JvmStatic
    fun opened(player: ServerPlayer, menu: AbstractContainerMenu) {
        opening?.let { menu shows it }
        val now = ItemWatch.at(player.level()) ?: return
        val stock = menu.stockFor(player) ?: return
        now.hands.opened(stock, (stock as? BlockStock)?.cell)
    }

    /**
     * [player] is about to close what they look into.
     */
    @JvmStatic
    fun closing(player: ServerPlayer) {
        val now = ItemWatch.at(player.level()) ?: return
        now.hands.changed(now.pockets(player), player.containerMenu.stocksFor(player))
    }

    /**
     * [player] clicks the slot [index] of [menu].
     */
    @JvmStatic
    fun clicking(player: Player, menu: AbstractContainerMenu, index: Int, input: ContainerInput, work: Runnable) {
        val now = if (player is ServerPlayer) ItemWatch.at(player.level()) else null
        if (now == null || player !is ServerPlayer) return work.run()
        val pockets = now.pockets(player)
        val slot = menu.slots.getOrNull(index)
        val throws = input == ContainerInput.THROW && menu.carried.isEmpty
        if (slot is ResultSlot && slot.hasItem()) {
            val grid = (slot as ResultSlotAccess).`tracel$grid`()
            val result = slot.item
            now.hands.crafting(
                player = pockets,
                grid = { grid.items.totals() },
                product = result.item.material,
                at = player.level().cell(menu.tableOf(player)),
                thrown = throws,
                damage = result.damageValue.takeIf { result.maxDamage > 0 },
            )
            return work.run()
        }
        val stocks = menu.stocksFor(player)
        if (throws && slot != null && slot.hasItem() && slot.container !== player.inventory) {
            menu.stockFor(player)?.let { now.hands.throwing(pockets, it.holder, slot.item.toItemKey()) }
        }
        val forged = menu is AnvilMenu && slot != null && slot.index == AnvilMenu.RESULT_SLOT && slot.hasItem()
        work.run()
        now.hands.changed(pockets, stocks, if (forged) CauseKind.ANVIL else CauseKind.PLAYER_ACTION)
    }

    /**
     * [player] pushes a button of [menu]: turns a page, takes a book, picks an enchantment.
     */
    @JvmStatic
    fun pushing(player: Player, menu: AbstractContainerMenu, work: Supplier<Boolean>): Boolean {
        val now = if (player is ServerPlayer) ItemWatch.at(player.level()) else null
        if (now == null || player !is ServerPlayer) return work.get()
        val stocks = menu.stocksFor(player)
        for (stock in stocks) {
            val lectern = (stock as? BlockStock)?.tile as? LecternBlockEntity ?: continue
            LecternPages.left(stock.cell, lectern.page)
            SignalCell.pressed(stock.cell, HolderId.Player(player.uuid))
        }
        val cause = if (menu is EnchantmentMenu) CauseKind.ENCHANT else CauseKind.PLAYER_ACTION
        return work.get().also { now.hands.changed(now.pockets(player), stocks, cause) }
    }

    /**
     * [item] of [player] goes to this [damage].
     */
    @JvmStatic
    fun worn(player: Entity?, item: ItemStack, damage: Int) {
        if (player !is ServerPlayer || !player.isLedgered) return
        val now = ItemWatch.at(player.level()) ?: return
        val before = item.damageValue
        val after = damage.coerceIn(0, item.maxDamage)
        if (after == before) return
        val key = item.toItemKey()
        now.material.worn(now.pockets(player), key, before, after)
        if (damage >= item.maxDamage) now.hands.wornOut(now.pockets(player), key)
    }

    /**
     * [player] is about to lose all they have but what they are allowed to keep.
     */
    @JvmStatic
    fun dropping(player: Entity) {
        if (player !is ServerPlayer) return
        val dropped = List(player.inventory.containerSize, player.inventory::getItem).totals()
        died(player, dropped)
    }

    fun died(player: ServerPlayer, dropped: Map<ItemKey, Long> = emptyMap()) {
        val now = ItemWatch.at(player.level()) ?: return
        now.hands.died(now.pockets(player), player.lastHurtByPlayer?.uuid, dropped)
    }

    /**
     * [player] is about to start anew, with what they have as it is.
     */
    @JvmStatic
    fun anew(player: ServerPlayer) {
        val now = ItemWatch.live ?: return
        now.material.reads.scheduleRebaseline(now.pockets(player))
    }

    private fun changed(player: Entity, cause: CauseKind) {
        if (player !is ServerPlayer) return
        val now = ItemWatch.at(player.level()) ?: return
        now.hands.changed(now.pockets(player), cause = cause)
    }

    private fun AbstractContainerMenu.tableOf(player: ServerPlayer): BlockPos =
        (this as? CraftingMenuAccess)?.`tracel$access`()?.evaluate { _, at -> at }?.orElse(null) ?: player.blockPosition()

    // A jukebox under the chest can take the disc a click put in before the click is read: read them together
    private fun AbstractContainerMenu.stocksFor(player: ServerPlayer): List<Stock> {
        val stock = stockFor(player) ?: return emptyList()
        return listOfNotNull(stock, (stock as? BlockStock)?.jukebox())
    }
}

/**
 * Whether the jukebox [at] this place takes its discs from the chest above.
 */
internal fun ServerLevel.playsFromAbove(at: BlockPos): Boolean =
    //? if >=26.4 {
    getBlockEntity(at) is JukeboxBlockEntity && JukeboxBlockEntity.isInPlaylistMode(this, at)
    //?} else {
    /*false
    *///?}

private fun BlockStock.jukebox(): BlockStock? {
    val below = at.below()
    return if (level.playsFromAbove(below)) BlockStock(level, below) else null
}
