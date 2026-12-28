package com.tracel.platform.mod.watch

import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.block.id
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.mod.command.CommandWatch
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.npc.villager.AbstractVillager
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.trading.MerchantOffer
import net.minecraft.world.level.block.Portal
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
        val now = live ?: return
        val all = CommandWatch.all
        val node = all?.root?.getChild(command.substringBefore(' '))
        val help = node?.let { all.getSmartUsage(it, player.createCommandSourceStack()).values.joinToString(" ") }
        now.command(player, command, help)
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
    fun raided(player: ServerPlayer, at: BlockPos) {
        live?.raided(player, at)
    }

    @JvmStatic
    fun beacon(player: ServerPlayer, work: Runnable) {
        val now = live
        work.run()
        if (now != null && player.level().server.isSameThread) now.beaconSet(player)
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
            slot = slot.serializedName,
            put = put,
            took = took,
        )
        return done
    }

    @JvmStatic
    fun <T> teleporting(player: ServerPlayer, work: Supplier<T>): T {
        return teleporting(player, howNow(player), work)
    }

    /**
     * [entity] ate something that throws it about.
     */
    @JvmStatic
    fun <T> jumping(entity: Entity, work: Supplier<T>): T {
        return if (entity is ServerPlayer) teleporting(entity, "chorus_fruit", work) else work.get()
    }

    private fun <T> teleporting(player: ServerPlayer, how: String?, work: Supplier<T>): T {
        val now = live
        if (now == null || how == null) return work.get()
        val from = player.cell
        val result = work.get()
        now.teleported(
            player = player,
            how = how,
            from = from,
            to = player.cell,
        )
        return result
    }

    private fun howNow(player: ServerPlayer): String? = Acting.acts.firstNotNullOfOrNull { act ->
        when (act) {
            is Act.Command -> "command"
            is Act.Living if act.entity is ThrownEnderpearl -> "ender_pearl"
            is Act.Living if act.entity === player -> portalAt(player)
            else -> null
        }
    }

    private fun portalAt(player: ServerPlayer): String? = BlockPos.betweenClosedStream(player.boundingBox)
        .map { player.level().getBlockState(it).block }
        .filter { it is Portal }
        .findFirst()
        .map { it.id }
        .orElse(null)
}
