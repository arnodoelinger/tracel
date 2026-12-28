package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.engine.model.event.EventKind
import com.tracel.platform.common.capture.ActorLog
import com.tracel.platform.game.blame.hit
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.at
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.entity.toBlockPos
import com.tracel.platform.paper.server.handle
import io.papermc.paper.command.brigadier.MessageComponentSerializer
import io.papermc.paper.event.player.AsyncChatEvent
import io.papermc.paper.event.player.PlayerNameEntityEvent
import io.papermc.paper.event.player.PlayerTradeEvent
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
import org.bukkit.Bukkit
import org.bukkit.entity.*
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityMountEvent
import org.bukkit.event.entity.EntityTameEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.entity.ProjectileLaunchEvent
import org.bukkit.event.player.*
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause
import org.bukkit.event.raid.RaidTriggerEvent
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent
import org.bukkit.inventory.EquipmentSlot
import java.util.*
import net.minecraft.world.entity.projectile.Projectile as GameProjectile

/**
 * The event log: what players say and type, when they come and go, how they die, what they shoot,
 * where they sleep, trade and teleport, and which carts they push.
 *
 * Nothing here is ever rolled back.
 */
internal class ActorEventListener(
    capture: EventCapture,
    private val actors: ActorCapture,
    private val log: ActorLog,
) : TracelListener(capture) {
    @Observes
    fun onChat(event: AsyncChatEvent) =
        actors.write(EventKind.CHAT, event.player.handle, PlainTextComponentSerializer.plainText().serialize(event.message()))

    @Observes
    fun onCommand(event: PlayerCommandPreprocessEvent) {
        val command = event.message.removePrefix("/")
        val known = Bukkit.getCommandMap().getCommand(command.substringBefore(' ').lowercase())
        actors.command(event.player.handle, command, help = known?.let { "${it.usage} ${it.description}" })
    }

    @Observes
    fun onJoin(event: PlayerJoinEvent) = actors.joined(event.player.handle)

    @Observes
    fun onQuit(event: PlayerQuitEvent) = actors.left(event.player.handle)

    @Observes
    fun onKick(event: PlayerKickEvent) =
        actors.kicked(event.player.handle, MessageComponentSerializer.message().serialize(event.reason()) as Component)

    @Observes
    fun onDeath(event: PlayerDeathEvent) = actors.died(event.player.handle, event.damageSource.handle)

    @Observes
    fun onRespawn(event: PlayerRespawnEvent) {
        if (event.respawnReason != PlayerRespawnEvent.RespawnReason.DEATH) return
        log.write(EventKind.RESPAWN, event.player.uniqueId, null, event.respawnLocation.toBlockPos())
    }

    @Observes
    fun onLaunch(event: ProjectileLaunchEvent) = actors.shot(event.entity.handle as GameProjectile)

    @Observes
    fun onDamage(event: EntityDamageEvent) {
        val source = event.damageSource.handle
        val damager = source.directEntity
        val victim = event.entity.handle
        if (victim is LivingEntity) actors.hit(
            victim = victim,
            source = source,
            damage = event.finalDamage,
            left = victim.health - event.finalDamage,
        ) else if (victim is ItemFrame && damager is ServerPlayer) actors.took(damager, victim, victim.item)
    }

    @Observes
    fun onClick(event: PlayerInteractEvent) {
        if (event.action != Action.RIGHT_CLICK_BLOCK || event.hand != EquipmentSlot.HAND) return
        event.clickedBlock?.let { actors.clicked(event.player.handle, it.at) }
    }

    @Observes
    fun onClick(event: PlayerInteractEntityEvent) = actors.clicked(
        player = event.player.handle,
        entity = event.rightClicked.handle,
        hand = if (event.hand == EquipmentSlot.HAND) InteractionHand.MAIN_HAND else InteractionHand.OFF_HAND,
    )

    @Observes
    fun onRaid(event: RaidTriggerEvent) {
        if (!event.raid.isStarted) actors.raided(event.player.handle, event.raid.location.block.at)
    }

    @Observes
    fun onTame(event: EntityTameEvent) {
        (event.owner as? Player)?.let { actors.tamed(it.handle, event.entity.handle) }
    }

    @Observes
    fun onName(event: PlayerNameEntityEvent) = actors.named(
        player = event.player.handle,
        entity = event.entity.handle,
        name = event.name?.let(PlainTextComponentSerializer.plainText()::serialize).orEmpty(),
    )

    @Observes
    fun onMount(event: EntityMountEvent) {
        (event.entity as? Player)?.let { actors.mounted(it.handle, event.mount.handle) }
    }

    @Observes
    fun onFish(event: PlayerFishEvent) {
        if (event.state == PlayerFishEvent.State.CAUGHT_ENTITY) event.caught?.let { actors.pulled(event.player.handle, it.handle) }
    }

    @Observes
    fun onStand(event: PlayerArmorStandManipulateEvent) = actors.dressed(
        player = event.player.handle,
        stand = event.rightClicked.handle as ArmorStand,
        slot = event.slot.name.lowercase(Locale.ROOT),
        put = event.playerItem.handle,
        took = event.armorStandItem.handle,
    )

    @Observes
    fun onPush(event: VehicleEntityCollisionEvent) {
        val player = event.entity as? Player ?: return
        (event.vehicle.handle as? AbstractMinecart)?.let { actors.pushed(player.handle, it) }
    }

    @Observes
    @Suppress("DEPRECATION")
    fun onSleep(event: PlayerBedEnterEvent) {
        if (event.bedEnterResult != PlayerBedEnterEvent.BedEnterResult.OK) return
        actors.write(EventKind.SLEEP, event.player.handle, event.bed.type.key.key, event.bed.at)
    }

    @Observes
    fun onTrade(event: PlayerTradeEvent) {
        val result = event.trade.result
        log.trade(
            player = event.player.uniqueId,
            result = result.type.key.key,
            amount = result.amount,
            price = event.trade.ingredients.filter { !it.type.isAir }.map { it.type.key.key to it.amount },
            trader = event.villager.type.key.key,
            at = event.villager.toBlockPos(),
        )
    }

    @Observes
    fun onTeleport(event: PlayerTeleportEvent) {
        if (event.cause !in TELEPORTS) return
        actors.teleported(
            player = event.player.handle,
            how = event.cause.name.lowercase(Locale.ROOT),
            from = event.from.toBlockPos(),
            to = event.to.toBlockPos(),
        )
    }

    companion {
        @Suppress("REMOVAL", "DEPRECATION")
        private val TELEPORTS = setOf(
            TeleportCause.COMMAND,
            TeleportCause.ENDER_PEARL,
            TeleportCause.CHORUS_FRUIT,
            TeleportCause.NETHER_PORTAL,
            TeleportCause.END_PORTAL,
            TeleportCause.END_GATEWAY,
        )
    }
}
