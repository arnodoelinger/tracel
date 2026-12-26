package com.tracel.platform.mod.capture.actor

import com.mojang.brigadier.CommandDispatcher
import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.store.ActorFacts
import com.tracel.platform.common.capture.ActorLog
import com.tracel.platform.common.capture.ActorWrites
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.mod.capture.Act
import com.tracel.platform.mod.capture.Acting
import com.tracel.platform.mod.capture.block.cell
import com.tracel.platform.mod.capture.block.id
import com.tracel.platform.mod.capture.block.isBed
import com.tracel.platform.mod.capture.entity.hit
import com.tracel.platform.mod.capture.entity.id
import com.tracel.platform.mod.server.cell
import com.tracel.platform.mod.server.worldId
import net.minecraft.commands.CommandSourceStack
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EquipmentSlot
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.projectile.FishingHook
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.trading.MerchantOffer
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.Portal
import net.minecraft.world.level.block.entity.BeaconBlockEntity
import java.util.*

private const val PUSH_QUIET_TICKS = 200L
private const val PUSHES_KEPT = 4_096
private const val PUSHED_SPEED_SQ = 0.04

/**
 * Takes what players do besides building to the event log. [commands] are those of the server.
 */
internal class ActorCapture(
    private val log: ActorLog,
    private val logging: (WorldId) -> LoggingSettings,
    private val facts: ActorFacts,
    private val writes: ActorWrites,
    private val commands: () -> CommandDispatcher<CommandSourceStack>?,
) {
    private val pushed = tickSet<Pair<UUID, UUID>>(PUSH_QUIET_TICKS, PUSHES_KEPT)
    private val beacons = HashMap<UUID, BlockPos>()

    fun write(kind: EventKind, player: ServerPlayer, text: String?, at: BlockPos = player.blockPosition()) =
        log.write(kind, player.uuid, text, player.level().cell(at))

    /**
     * [player] runs [command], typed without a slash.
     */
    fun command(player: ServerPlayer, command: String) {
        val source = player.createCommandSourceStack()
        val node = commands()?.root?.getChild(command.substringBefore(' '))
        val help = node?.let { commands()?.getSmartUsage(it, source)?.values?.joinToString(" ") }
        log.command(player.uuid, "/$command", help, player.cell)
    }

    /**
     * [player] clicks the block [at].
     */
    fun clicked(player: ServerPlayer, at: BlockPos) {
        val level = player.level()
        val state = level.getBlockState(at)
        when {
            state.isBed -> write(EventKind.CLICK, player, state.block.id, at)
            state.block === Blocks.LODESTONE && player.mainHandItem.`is`(Items.COMPASS) -> compassSet(player, at)
            level.getBlockEntity(at) is BeaconBlockEntity -> beaconOpened(player, at)
        }
    }

    /**
     * [source] was the end of [player].
     */
    fun died(player: ServerPlayer, source: DamageSource) {
        val direct = source.directEntity
        val killer = (source.entity as? ServerPlayer)?.gameProfile?.name
            ?: source.entity?.type?.id
            ?: (direct as? FallingBlockEntity)?.let { "falling ${it.blockState.block.id}" }
            ?: direct?.type?.id
            ?: source.typeHolder().unwrapKey().map { it.identifier().path }.orElse(source.msgId)
        log.death(player.uuid, killer, player.cell)
    }

    fun shot(projectile: Projectile) {
        val player = projectile.owner as? ServerPlayer ?: return
        if (projectile !is FishingHook) write(EventKind.SHOOT, player, projectile.type.id)
    }

    /**
     * [source] does [damage] to [victim], who has this much health [left].
     */
    fun hit(
        victim: LivingEntity,
        source: DamageSource,
        damage: Float,
        left: Float,
    ) {
        val direct = source.directEntity ?: return
        val shooter = (direct as? Projectile)?.owner as? ServerPlayer
        val player = shooter ?: direct as? ServerPlayer ?: return
        if (victim !is ServerPlayer && !logging(player.level().worldId).entityDamage) return
        log.hit(
            player = player.uuid,
            victim = (victim as? ServerPlayer)?.let { "@${it.gameProfile.name}" } ?: victim.type.id,
            projectile = if (shooter != null) direct.type.id else null,
            damage = damage.toDouble(),
            left = left.toDouble(),
            at = victim.cell,
            about = victim.uuid,
        )
    }

    /**
     * [player] clicks [entity] with this [hand].
     */
    fun clicked(player: ServerPlayer, entity: Entity, hand: InteractionHand) {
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

    /**
     * [player] hits [entity], which is [work].
     */
    fun hitting(player: ServerPlayer, entity: Entity, work: () -> Unit) {
        val inside = (entity as? ItemFrame)?.item?.known
        work()
        if (inside != null && entity.item.isEmpty) log.frameTook(
            player = player.uuid,
            inside = inside,
            at = entity.cell,
            frame = entity.uuid,
        )
    }

    /**
     * [player] swaps what [stand] wears in this [slot], [took], for [put].
     */
    fun dressed(player: ServerPlayer, stand: ArmorStand, slot: EquipmentSlot, put: ItemStack, took: ItemStack) = log.stand(
        player = player.uuid,
        slot = slot.serializedName,
        put = put.known,
        took = took.known,
        at = stand.cell,
    )

    fun pushed(player: ServerPlayer, cart: AbstractMinecart) {
        if (cart.deltaMovement.lengthSqr() > PUSHED_SPEED_SQ) return
        if (cart is MinecartTNT) HitActor.hit(cart, HolderId.Player(player.uuid))
        if (pushed.add(player.uuid to cart.uuid)) write(EventKind.PUSH, player, cart.type.id, cart.blockPosition())
    }

    fun pulled(player: ServerPlayer, entity: Entity) =
        write(EventKind.PULL, player, (entity as? ItemEntity)?.item?.known ?: entity.type.id, entity.blockPosition())

    fun traded(player: ServerPlayer, trader: Entity, offer: MerchantOffer) = log.trade(
        player = player.uuid,
        result = offer.result.known.orEmpty(),
        amount = offer.result.count,
        price = listOf(offer.baseCostA, offer.costB).mapNotNull { cost -> cost.known?.let { it to cost.count } },
        trader = trader.type.id,
        at = trader.cell,
    )

    /**
     * [player] goes from one place to another by [work] in no time, unless it is just a step or a correction.
     */
    fun <T> teleporting(player: ServerPlayer, how: String? = howNow(player), work: () -> T): T {
        if (how == null) return work()
        val from = player.cell
        val result = work()
        if (player.cell != from) write(EventKind.TELEPORT, player, how)
        return result
    }

    /**
     * [player] opened the beacon [at] this place.
     */
    fun beaconOpened(player: ServerPlayer, at: BlockPos) {
        beacons[player.uuid] = at.immutable()
    }

    /**
     * [player] picks what their beacon does, which is [work].
     */
    fun beaconSet(player: ServerPlayer, work: () -> Unit) {
        val at = beacons[player.uuid]
        val before = at?.let { effects(player.level(), it) }
        work()
        if (at == null || before == null) return
        val after = effects(player.level(), at) ?: return
        val [primary, secondary] = after
        if (after != before) log.beacon(
            player = player.uuid,
            primary = primary,
            secondary = secondary,
            at = player.level().cell(at),
        )
    }

    fun compassSet(player: ServerPlayer, lodestone: BlockPos) = log.compass(player.uuid, player.level().cell(lodestone))

    fun mode(player: ServerPlayer) {
        val mode = player.gameMode().id
        val millis = System.currentTimeMillis()
        writes.submit { facts.noteMode(player.uuid, mode, millis) }
    }

    fun opened(player: ServerPlayer) {
        val millis = System.currentTimeMillis()
        writes.submit { facts.openVisit(player.uuid, millis) }
    }

    fun closed(player: ServerPlayer) {
        val _ = beacons.remove(player.uuid)
        val millis = System.currentTimeMillis()
        writes.submit { facts.closeVisit(player.uuid, millis) }
    }

    private fun howNow(player: ServerPlayer): String? = Acting.acts.firstNotNullOfOrNull { act ->
        when (act) {
            is Act.Command -> "command"
            is Act.Living if act.entity is ThrownEnderpearl -> "ender_pearl"
            is Act.Living if act.entity === player -> portalAt(player)
            else -> null
        }
    }

    // The portals of the game are called like the ways they are
    private fun portalAt(player: ServerPlayer): String? = BlockPos.betweenClosedStream(player.boundingBox)
        .map { player.level().getBlockState(it).block }
        .filter { it is Portal }
        .findFirst()
        .map { it.id }
        .orElse(null)

    private fun effects(level: ServerLevel, at: BlockPos): Pair<String?, String?>? {
        val beacon = level.getBlockEntity(at) as? BeaconBlockEntity ?: return null
        val kept = beacon.saveCustomOnly(level.registryAccess())
        fun effect(name: String) = kept.getString(name).map { it.removePrefix("minecraft:") }.orElse(null)
        return effect("primary_effect") to effect("secondary_effect")
    }
}

private val ItemStack.known: String? get() = if (isEmpty) null else BuiltInRegistries.ITEM.getKey(item).path
