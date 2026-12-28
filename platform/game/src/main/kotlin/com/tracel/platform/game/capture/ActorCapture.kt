package com.tracel.platform.game.capture

import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.store.ActorFacts
import com.tracel.platform.common.capture.ActorLog
import com.tracel.platform.common.capture.ActorWrites
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.blame.hit
import com.tracel.platform.game.block.id
import com.tracel.platform.game.block.isBed
import com.tracel.platform.game.cell
import com.tracel.platform.game.entity.id
import com.tracel.platform.game.tagOutput
import com.tracel.platform.game.worldId
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.trading.MerchantOffer
import net.minecraft.world.level.GameType
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BeaconBlockEntity
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import com.tracel.engine.model.world.BlockPos as Cell

private const val PUSH_QUIET_TICKS = 200L
private const val PUSHES_KEPT = 4_096
private const val PUSHED_SPEED_SQ = 0.04
private const val TYPED_TICKS = 2L
private const val KICKED_TICKS = 100L
private const val TRAIL_BLOCKS_SQ = 16.0 * 16.0
private const val TRAIL_TICKS = 100L
private const val TRAIL_EVERY_TICKS = 20L

/**
 * Takes what players do besides building to the event log.
 */
public class ActorCapture(
    private val log: ActorLog,
    private val logging: (WorldId) -> LoggingSettings,
    private val facts: ActorFacts,
    private val writes: ActorWrites,
) {
    private val pushed = tickSet<Pair<UUID, UUID>>(PUSH_QUIET_TICKS, PUSHES_KEPT)
    private val typed = tickMap<UUID, String>(TYPED_TICKS)
    private val kicked = tickSet<UUID>(KICKED_TICKS)
    private val trail = ConcurrentHashMap<UUID, Point>()
    private val beacons = ConcurrentHashMap<UUID, Beacon>()

    private class Point(val at: Cell, val tick: Long)

    private class Beacon(val at: BlockPos, val gave: Pair<String?, String?>)

    public fun write(kind: EventKind, player: ServerPlayer, text: String?, at: BlockPos = player.blockPosition()): Unit =
        log.write(kind, player.uuid, text, player.level().cell(at))

    public fun joined(player: ServerPlayer) {
        log.joined(player.uuid, player.gameProfile.name, player.cell)
    }

    public fun left(player: ServerPlayer) {
        val _ = trail.remove(player.uuid)
        write(EventKind.QUIT, player, null)
    }

    public fun follow(players: Collection<ServerPlayer>) {
        val now = GameClock.now()
        if (now % TRAIL_EVERY_TICKS != 0L) return
        for (player in players) {
            val at = player.cell
            val last = trail.getOrPut(player.uuid) { Point(at, now) }
            if (now - last.tick < TRAIL_TICKS || at.world == last.at.world && at.isNear(last.at)) continue
            trail[player.uuid] = Point(at, now)
            if (logging(at.world).positions) log.write(EventKind.POSITION, player.uuid, null, at)
        }
    }

    public fun command(player: ServerPlayer, command: String, help: String?) {
        typed.put(player.uuid, command)
        log.command(player.uuid, "/$command", help, player.cell)
    }

    public fun clicked(player: ServerPlayer, at: BlockPos) {
        val level = player.level()
        val state = level.getBlockState(at)
        when {
            state.isBed -> write(EventKind.CLICK, player, state.block.id, at)
            state.block === Blocks.LODESTONE && player.mainHandItem.`is`(Items.COMPASS) -> compassSet(player, at)
            level.getBlockEntity(at) is BeaconBlockEntity -> beaconOpened(player, at)
        }
    }

    public fun died(player: ServerPlayer, source: DamageSource) {
        log.death(player.uuid, (source.entity as? ServerPlayer)?.gameProfile?.name ?: source.what, player.cell)
    }

    /**
     * [player] is thrown out for this [reason].
     */
    public fun kicked(player: ServerPlayer, reason: Component) {
        val server = player.level().server
        // Everybody goes when it stops
        if (!server.isRunning || !kicked.add(player.uuid)) return
        val run = CommandRun.current
        val by = when (val who = if (run == null) kicker(player) else run.who) {
            is HolderId.Player -> server.playerList.getPlayer(who.uuid)?.let { "@${it.gameProfile.name}" }
            null -> null
            else -> Blocks.COMMAND_BLOCK.id
        }
        log.kick(
            player = player.uuid,
            by = by ?: if (run == null) "server" else "console",
            reason = reason.string.replace(COLOR, "").replace(SPACES, " ").trim(),
            at = player.cell,
        )
    }

    public fun shot(projectile: Projectile) {
        val player = projectile.owner as? ServerPlayer ?: return
        if (projectile !is FishingHook) write(EventKind.SHOOT, player, projectile.type.id)
    }

    public fun hit(
        victim: LivingEntity,
        source: DamageSource,
        damage: Double,
        left: Double,
    ) {
        val direct = source.directEntity
        val shooter = (direct as? Projectile)?.owner as? ServerPlayer
        val player = shooter ?: direct as? ServerPlayer
        if (player == null) {
            if (victim is ServerPlayer) hurt(victim, source, damage, left)
            return
        }
        if (victim !is ServerPlayer && !logging(player.level().worldId).entityDamage) return
        log.hit(
            player = player.uuid,
            victim = (victim as? ServerPlayer)?.let { "@${it.gameProfile.name}" } ?: victim.type.id,
            projectile = if (shooter != null) direct.type.id else null,
            damage = damage,
            left = left,
            at = victim.cell,
            about = victim.uuid,
        )
    }

    public fun clicked(player: ServerPlayer, entity: Entity, hand: InteractionHand) {
        if (entity !is ItemFrame) return
        val inside = entity.item.known
        if (inside != null && hand != InteractionHand.MAIN_HAND) return
        log.frameUsed(
            player = player.uuid,
            inside = inside,
            held = player.getItemInHand(hand).known,
            at = entity.cell,
        )
    }

    public fun took(player: ServerPlayer, frame: ItemFrame, inside: ItemStack): Unit = log.frameTook(
        player = player.uuid,
        inside = inside.known ?: return,
        at = frame.cell,
        frame = frame.uuid,
    )

    public fun dressed(player: ServerPlayer, stand: ArmorStand, slot: String, put: ItemStack, took: ItemStack): Unit = log.stand(
        player = player.uuid,
        slot = slot,
        put = put.known,
        took = took.known,
        at = stand.cell,
    )

    public fun pushed(player: ServerPlayer, cart: AbstractMinecart) {
        if (cart.deltaMovement.lengthSqr() > PUSHED_SPEED_SQ) return
        if (cart is MinecartTNT) HitActor.hit(cart, HolderId.Player(player.uuid))
        if (pushed.add(player.uuid to cart.uuid)) write(EventKind.PUSH, player, cart.type.id, cart.blockPosition())
    }

    public fun pulled(player: ServerPlayer, entity: Entity): Unit =
        write(EventKind.PULL, player, (entity as? ItemEntity)?.item?.known ?: entity.type.id, entity.blockPosition())

    public fun traded(player: ServerPlayer, trader: Entity, offer: MerchantOffer): Unit = log.trade(
        player = player.uuid,
        result = offer.result.known.orEmpty(),
        amount = offer.result.count,
        price = listOf(offer.baseCostA, offer.costB).mapNotNull { cost -> cost.known?.let { it to cost.count } },
        trader = trader.type.id,
        at = trader.cell,
    )

    public fun teleported(player: ServerPlayer, how: String, from: Cell, to: Cell) {
        if (from == to) return
        trail[player.uuid] = Point(to, GameClock.now())
        log.write(EventKind.TELEPORT, player.uuid, how, to)
    }

    public fun raided(player: ServerPlayer, at: BlockPos): Unit = write(EventKind.RAID, player, null, at)

    public fun tamed(player: ServerPlayer, entity: Entity): Unit = about(EventKind.TAME, player, entity)

    public fun named(player: ServerPlayer, entity: Entity, name: String): Unit =
        about(EventKind.NAME, player, entity, "${entity.type.id} $name")

    public fun mounted(player: ServerPlayer, entity: Entity) {
        if (player.tickCount > 0 && !player.isChangingDimension) about(EventKind.MOUNT, player, entity)
    }

    public fun beaconOpened(player: ServerPlayer, at: BlockPos) {
        beacons[player.uuid] = Beacon(at.immutable(), effects(player.level(), at) ?: return)
    }

    public fun beaconSet(player: ServerPlayer) {
        val beacon = beacons[player.uuid] ?: return
        val now = effects(player.level(), beacon.at) ?: return
        if (now == beacon.gave) return
        beacons[player.uuid] = Beacon(beacon.at, now)
        val [primary, secondary] = now
        log.beacon(
            player = player.uuid,
            primary = primary,
            secondary = secondary,
            at = player.level().cell(beacon.at),
        )
    }

    public fun compassSet(player: ServerPlayer, lodestone: BlockPos): Unit = log.compass(player.uuid, player.level().cell(lodestone))

    public fun mode(player: ServerPlayer, mode: GameType = player.gameMode()) {
        val millis = System.currentTimeMillis()
        writes.submit { facts.noteMode(player.uuid, mode.id, millis) }
    }

    public fun opened(player: ServerPlayer) {
        val millis = System.currentTimeMillis()
        writes.submit { facts.openVisit(player.uuid, millis) }
    }

    public fun closed(player: ServerPlayer) {
        beaconSet(player)
        val _ = beacons.remove(player.uuid)
        val millis = System.currentTimeMillis()
        writes.submit { facts.closeVisit(player.uuid, millis) }
    }

    private fun about(
        kind: EventKind,
        player: ServerPlayer,
        entity: Entity,
        text: String = entity.type.id,
    ): Unit = log.write(
        kind = kind,
        player = player.uuid,
        text = text,
        at = entity.cell,
        about = entity.uuid,
    )

    // A command of another plugin does not say who runs it
    private fun kicker(player: ServerPlayer): HolderId? {
        val name = player.gameProfile.name
        var by: UUID? = null
        typed.forEachFresh { who, command -> if (command.split(' ').any { it.equals(name, ignoreCase = true) }) by = who }
        return by?.let(HolderId::Player)
    }

    private fun hurt(
        player: ServerPlayer,
        source: DamageSource,
        damage: Double,
        left: Double,
    ) {
        val taken = minOf(damage, player.health.toDouble())
        if (taken <= 0) return
        val cause = (source.entity as? ServerPlayer)?.let { "@${it.gameProfile.name}" } ?: source.what
        log.hurt(
            player = player.uuid,
            cause = cause,
            kind = if (source.`is`(DamageTypeTags.IS_FIRE)) "fire" else cause,
            damage = taken,
            left = left,
            at = player.cell,
        )
    }

    private fun effects(level: ServerLevel, at: BlockPos): Pair<String?, String?>? {
        val beacon = level.getBlockEntity(at) as? BeaconBlockEntity ?: return null
        val kept = tagOutput(level.registryAccess()).also(beacon::saveCustomOnly).buildResult()
        fun effect(name: String) = kept.getString(name).map { it.removePrefix("minecraft:") }.orElse(null)
        return effect("primary_effect") to effect("secondary_effect")
    }

    companion {
        private val COLOR = Regex("§.")
        private val SPACES = Regex("\\s+")
    }
}

private fun Cell.isNear(other: Cell): Boolean {
    val dx = (x - other.x).toDouble()
    val dy = (y - other.y).toDouble()
    val dz = (z - other.z).toDouble()
    return dx * dx + dy * dy + dz * dz < TRAIL_BLOCKS_SQ
}

private val DamageSource.what: String
    get() = (directEntity as? FallingBlockEntity)?.let { "falling ${it.blockState.block.id}" }
        ?: entity?.type?.id
        ?: directEntity?.type?.id
        ?: typeHolder().unwrapKey().map { it.identifier().path }.orElse(msgId)

private val ItemStack.known: String? get() = if (isEmpty) null else BuiltInRegistries.ITEM.getKey(item).path
