package com.tracel.platform.mod.watch

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.game.blame.hit
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.mod.capture.entity.EntityTurns
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.animal.equine.AbstractHorse
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.monster.Creeper
import net.minecraft.world.entity.npc.InventoryCarrier
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.vehicle.ContainerEntity
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT
import net.minecraft.world.item.trading.Merchant
import java.util.function.Supplier

/**
 * Where the mixins report to about entities.
 *
 * Without [live] nothing is written.
 */
internal object EntityWatch {
    @Volatile
    var live: Watching? = null

    /**
     * What entities go to, and what players do.
     */
    class Watching(val entities: EntityTurns, val actors: ActorCapture)

    /**
     * [entity] was put into the world.
     */
    @JvmStatic
    fun came(entity: Entity) {
        val now = live ?: return
        if (!entity.isHere || Acting.acts.firstOrNull() === Act.Settling) return
        now.entities.came(entity)
        val _ = GroundWatch.came(entity)
        if (entity is Projectile) now.actors.shot(entity)
    }

    /**
     * [entity] is about to go for this [reason].
     */
    @JvmStatic
    fun going(entity: Entity, reason: Entity.RemovalReason) {
        val now = live ?: return
        if (!entity.isHere || entity.isRemoved) return
        // Who broke it is forgotten once its end is written
        GroundWatch.going(entity, reason)
        now.entities.going(entity, reason)
    }

    /**
     * [source] takes [entity] down to [health].
     */
    @JvmStatic
    fun hurt(entity: LivingEntity, source: DamageSource, health: Float) {
        val now = live ?: return
        if (!entity.isHere) return
        now.actors.hit(
            victim = entity,
            source = source,
            damage = (entity.health - health).toDouble(),
            left = health.toDouble(),
        )
        now.entities.hurt(entity, source, health)
    }

    /**
     * [source] does [damage] to [entity], which breaks rather than bleeds.
     */
    @JvmStatic
    fun struck(entity: Entity, source: DamageSource, damage: Float) {
        val now = live ?: return
        if (!entity.isHere) return
        if (entity is ArmorStand) now.actors.hit(
            victim = entity,
            source = source,
            damage = damage.toDouble(),
            left = entity.health.toDouble(),
        )
        now.entities.struck(entity, source)
    }

    /**
     * [player] clicks [entity] with this [hand].
     */
    @JvmStatic
    fun <T> touching(player: Entity, entity: Entity, hand: InteractionHand, work: Supplier<T>): T {
        val now = live
        if (now == null || player !is ServerPlayer) return work.get()
        now.actors.clicked(player, entity, hand)
        return Acting.during(Act.Touching(player, entity, hits = false)) {
            // Those have their own events: what they carry changes with every click
            if (!entity.carries) now.entities.changing(entity)
            ItemWatch.at(player.level(), LoggingSettings::entities)?.run { hulls.changing(hull(entity), pockets(player)) }
            work.get().also { HandWatch.changed(player) }
        }
    }

    /**
     * [player] hits [entity].
     */
    @JvmStatic
    fun hitting(player: Entity, entity: Entity, work: Runnable) {
        val now = live
        if (now == null || player !is ServerPlayer) return work.run()
        val inside = (entity as? ItemFrame)?.item?.copy()
        Acting.run(Act.Touching(player, entity, hits = true), work)
        if (inside != null && entity.item.isEmpty) now.actors.took(player, entity, inside)
    }

    /**
     * [entity] is about to get a leash, a name, a seat or an owner, or to lose it.
     */
    @JvmStatic
    fun changing(entity: Entity) {
        if (entity.isHere) live?.entities?.changing(entity)
    }

    /**
     * [entity] is about to be called [name]: a player does that with a name tag.
     */
    @JvmStatic
    fun naming(entity: Entity, name: Component?) {
        changing(entity)
        val act = Acting.acts.firstOrNull() as? Act.Touching ?: return
        if (name != null && act.entity === entity && !act.hits) live?.actors?.named(act.player, entity, name.string)
    }

    /**
     * [entity] sits on [vehicle] now.
     */
    @JvmStatic
    fun mounted(entity: Entity, vehicle: Entity) {
        if (entity is ServerPlayer) live?.actors?.mounted(entity, vehicle)
    }

    /**
     * [entity] gets off, unless it sits nowhere.
     */
    @JvmStatic
    fun dismounting(entity: Entity) {
        if (entity.vehicle != null) changing(entity)
    }

    /**
     * [player] tames [entity].
     */
    @JvmStatic
    fun taming(player: Entity, entity: Entity) {
        val now = live
        if (now == null || !entity.isHere) return
        now.entities.changing(entity, HolderId.Player(player.uuid))
        if (player is ServerPlayer) now.actors.tamed(player, entity)
    }

    /**
     * A command writes into [entity].
     */
    @JvmStatic
    fun rewriting(entity: Entity) {
        (val who, val cause) = CommandRun.current ?: return
        if (entity.isHere) live?.entities?.changing(entity, who, cause)
    }

    /**
     * Somebody lit [creeper].
     */
    @JvmStatic
    fun lit(creeper: Creeper) {
        val player = Acting.player ?: return
        BlockWatch.live?.triggers?.recordCreeperIgnition(creeper.uuid, HolderId.Player(player.uuid))
    }

    /**
     * [source] lit the fuse of [cart].
     */
    @JvmStatic
    fun lit(cart: MinecartTNT, source: DamageSource?) {
        val player = source?.entity as? ServerPlayer ?: Acting.player ?: return
        HitActor.hit(cart, HolderId.Player(player.uuid), projectile = source?.directEntity is Projectile)
    }

    private val Entity.carries: Boolean
        get() = this is ContainerEntity || this is AbstractHorse || this is Merchant || this is InventoryCarrier || this is ArmorStand

    private val Entity.isHere: Boolean get() = (level() as? ServerLevel)?.server?.isSameThread == true
}
