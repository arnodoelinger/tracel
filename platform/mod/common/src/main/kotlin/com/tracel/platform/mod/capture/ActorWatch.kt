package com.tracel.platform.mod.capture

import com.tracel.platform.mod.capture.actor.ActorCapture
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.npc.villager.AbstractVillager
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.trading.MerchantOffer
import java.util.function.Supplier

/**
 * Where the mixins report to about players.
 *
 * Without [live] nothing is written.
 */
internal object ActorWatch {
    @Volatile
    var live: ActorCapture? = null

    @JvmStatic
    fun typed(player: ServerPlayer, command: String) {
        live?.command(player, command)
    }

    /**
     * [player] clicks the block [at] with this [hand].
     */
    @JvmStatic
    fun clicked(player: ServerPlayer, hand: InteractionHand, at: BlockPos) {
        if (hand == InteractionHand.MAIN_HAND) live?.clicked(player, at)
    }

    @JvmStatic
    fun mode(player: ServerPlayer) {
        live?.mode(player)
    }

    @JvmStatic
    fun opened(player: ServerPlayer) {
        live?.opened(player)
    }

    @JvmStatic
    fun closed(player: ServerPlayer) {
        live?.closed(player)
    }

    @JvmStatic
    fun beacon(player: ServerPlayer, work: Runnable) {
        val now = live
        if (now == null || !player.level().server.isSameThread) work.run() else now.beaconSet(player, work::run)
    }

    @JvmStatic
    fun pushed(by: Entity, cart: AbstractMinecart) {
        if (by is ServerPlayer) live?.pushed(by, cart)
    }

    @JvmStatic
    fun pulled(hook: FishingHook, caught: Entity) {
        (hook.owner as? ServerPlayer)?.let { live?.pulled(it, caught) }
    }

    @JvmStatic
    fun traded(trader: AbstractVillager, offer: MerchantOffer) {
        (trader.tradingPlayer as? ServerPlayer)?.let { live?.traded(it, trader, offer) }
    }

    /**
     * [player] swaps what [stand] wears for what they have [held], if [work] lets them.
     */
    @JvmStatic
    fun dressing(
        player: Entity,
        stand: ArmorStand,
        slot: EquipmentSlot,
        held: ItemStack,
        work: Supplier<Boolean>,
    ): Boolean {
        val took = stand.getItemBySlot(slot).copy()
        val put = held.copy()
        val done = work.get()
        if (done && player is ServerPlayer) live?.dressed(
            player = player,
            stand = stand,
            slot = slot,
            put = put,
            took = took,
        )
        return done
    }

    @JvmStatic
    fun <T> teleporting(player: ServerPlayer, work: Supplier<T>): T {
        val now = live ?: return work.get()
        return now.teleporting(player, work = work::get)
    }

    /**
     * [entity] ate something that throws it about.
     */
    @JvmStatic
    fun <T> jumping(entity: Entity, work: Supplier<T>): T {
        val now = live
        if (now == null || entity !is ServerPlayer) return work.get()
        return now.teleporting(entity, "chorus_fruit", work::get)
    }
}
