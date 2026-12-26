package com.tracel.platform.mod.capture

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.items.GroundCapture
import com.tracel.platform.common.capture.items.OrbCapture
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.mod.capture.block.cell
import com.tracel.platform.mod.capture.block.origin
import com.tracel.platform.mod.capture.entity.behind
import com.tracel.platform.mod.capture.entity.isScenery
import com.tracel.platform.mod.capture.items.*
import com.tracel.platform.mod.mixin.access.ItemEntityAccess
import com.tracel.platform.mod.mixin.access.OrbAccess
import com.tracel.platform.mod.server.ModTicks
import com.tracel.platform.mod.server.cell
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.Container
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.ExperienceOrb
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.Mob
import net.minecraft.world.entity.Shearable
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.BlockAttachedEntity
import net.minecraft.world.entity.decoration.ItemFrame
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.item.ItemEntity
import net.minecraft.world.entity.monster.piglin.Piglin
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.item.ItemStack
import java.util.*
import java.util.function.Supplier

// TODO: so long a thing lies before the game takes it away de jure, but it should be changed
private const val LIFETIME = 6_000
private const val FAKE_DELAY = 32_767
private const val VOID = 64
private const val BROKEN_TICKS = 100L

/**
 * Where the mixins report to about what lies on the ground, flies,
 * and stands about as an entity.
 */
internal object GroundWatch {
    // Whoever takes it tells of it: its leaving is no news
    private var taken: Entity? = null
    private var takenCount = 0
    private var hurting: Entity? = null
    private var dropper: Entity? = null
    private var dying: Death? = null
    private var popping = false
    private var apart = false

    // The game says whom it is for only after it is there
    private val unsure = ArrayList<ItemEntity>()
    private val broken = tickSet<UUID>(BROKEN_TICKS)

    private class Death(val entity: LivingEntity) {
        var told = false
    }

    /**
     * [entity] was not there a moment ago.
     */
    fun came(entity: Entity) = when (entity) {
        is ItemEntity -> dropped(entity)
        is ExperienceOrb -> ItemWatch.at(entity.level())?.orbs?.appeared(entity.seen())
        is Projectile -> shot(entity)
        else -> if (entity.isScenery) placed(entity) else null
    }

    /**
     * [entity] is about to go for this [reason].
     */
    fun going(entity: Entity, reason: Entity.RemovalReason) {
        if (!reason.shouldDestroy() || entity === taken) return
        if (entity.dropsSelf) return broken(entity)
        val now = ItemWatch.at(entity.level()) ?: return
        when (entity) {
            is ItemEntity -> when {
                entity.age >= LIFETIME -> now.ground.despawned(entity.uuid, entity.origin)
                entity === hurting || reason == Entity.RemovalReason.KILLED || entity.isInVoid ->
                    now.ground.perished(entity.uuid, SinkKind.HAZARD)
                else -> now.ground.perished(entity.uuid, SinkKind.UNATTRIBUTED)
            }
            is ExperienceOrb -> {
                val old = (entity as OrbAccess).`tracel$age`() >= LIFETIME
                now.orbs.perished(entity.seen(), if (old) SinkKind.DESPAWN else SinkKind.UNATTRIBUTED)
            }
            is Projectile -> now.projectiles.perished(entity.uuid, entity.origin)
        }
    }

    /**
     * The command that dropped things is over, and all is known of them.
     */
    fun settle() {
        if (unsure.isEmpty()) return
        val items = unsure.toList()
        unsure.clear()
        for (item in items) ItemWatch.at(item.level())?.ground?.appeared(item.seen())
    }

    /**
     * [work] hurts [item], perhaps for good.
     */
    @JvmStatic
    fun hurting(item: ItemEntity, work: Supplier<Boolean>): Boolean {
        hurting = item
        try {
            return work.get()
        } finally {
            hurting = null
        }
    }

    /**
     * [from] lets things fall while [work] goes on.
     */
    @JvmStatic
    fun <T> dropping(from: Entity, work: Supplier<T>): T {
        val before = dropper
        dropper = from
        try {
            return work.get()
        } finally {
            dropper = before
        }
    }

    /**
     * A block becomes the items [work] drops.
     */
    fun apart(work: Runnable) {
        if (!ModTicks.here) return work.run()
        val before = apart
        apart = true
        try {
            work.run()
        } finally {
            apart = before
        }
    }

    /**
     * [work] lets something out of a block.
     */
    @JvmStatic
    fun popping(work: Runnable) {
        if (!ModTicks.here) return work.run()
        popping = true
        try {
            work.run()
        } finally {
            popping = false
        }
    }

    /**
     * [entity] dies, and [work] drops what it leaves.
     */
    @JvmStatic
    fun dying(entity: LivingEntity, work: Runnable) {
        if (entity is ServerPlayer) {
            HandWatch.died(entity)
            return work.run()
        }
        broken(entity)
        if (entity is ArmorStand) return work.run()
        val before = dying
        dying = Death(entity)
        try {
            work.run()
        } finally {
            dying = before
        }
    }

    /**
     * [entity] breaks or dies. The first word of it counts.
     */
    @JvmStatic
    fun broken(entity: Entity) {
        val now = ItemWatch.at(entity.level(), LoggingSettings::entities) ?: return
        if (!broken.add(entity.uuid)) return
        val hull = now.hull(entity)
        now.hulls.destroyed(
            hull = hull,
            by = entity.killer ?: behind()?.who ?: now.hulls.blastedOrDispensed(hull).takeIf { entity is BlockAttachedEntity },
        )
    }

    /**
     * [player] touches [item], and [work] gives it to them if it can.
     */
    @JvmStatic
    fun picking(item: ItemEntity, player: Player, work: Runnable) {
        if (item.isFrozen || RollbackWatch.frozen(HolderId.Player(player.uuid))) return
        val now = ItemWatch.at(item.level())
        if (now == null || player !is ServerPlayer) return work.run()
        val before = item.item.copy()
        taking(item, work)
        val left = if (item.isRemoved) 0 else item.item.count
        if (left < before.count) now.ground.picked(
            pile = item.uuid,
            at = item.origin,
            goods = before.goods(),
            many = (before.count - left).toLong(),
            player = now.pockets(player),
            emptied = left == 0,
        )
    }

    /**
     * [mob] picks [item] up, as much of it as [work] says it takes.
     */
    @JvmStatic
    fun picking(item: ItemEntity, mob: LivingEntity, work: Runnable) {
        if (item.isFrozen || RollbackWatch.frozen(HolderId.Entity(mob.uuid))) return
        val now = ItemWatch.at(item.level()) ?: return work.run()
        val before = item.item.copy()
        taking(item, work)
        val many = takenCount.coerceAtMost(before.count)
        if (many > 0) now.ground.pickedByMob(
            pile = item.uuid,
            at = item.origin,
            goods = before.goods(),
            many = many.toLong(),
            mob = mob.uuid,
            emptied = item.isRemoved,
        )
        if (item.isRemoved && many < before.count) now.ground.perished(item.uuid, SinkKind.UNATTRIBUTED)
    }

    /**
     * So [many] of [item] go to a mob.
     */
    @JvmStatic
    fun took(item: Entity, many: Int) {
        if (item === taken) takenCount += many
    }

    /**
     * A hopper takes [item] into [container].
     */
    @JvmStatic
    fun sucking(container: Container, item: ItemEntity, work: Supplier<Boolean>): Boolean {
        if (item.isFrozen || RollbackWatch.frozen(container.holder())) return false
        val now = ItemWatch.at(item.level()) ?: return work.get()
        val into = container.holder() ?: return work.get()
        val before = item.item.copy()
        var done = false
        taking(item) { done = work.get() }
        val left = if (item.isRemoved) 0 else item.item.count
        if (left < before.count) now.ground.sucked(
            pile = item.uuid,
            at = item.origin,
            goods = before.goods(),
            many = (before.count - left).toLong(),
            into = into,
        )
        return done
    }

    /**
     * [from] is about to become a part of [into].
     */
    @JvmStatic
    fun merging(into: ItemEntity, from: ItemEntity, work: Runnable) {
        if (into.isFrozen || from.isFrozen) return
        val now = ItemWatch.at(into.level()) ?: return work.run()
        // Whoever picks those up must take them from the right holder
        if (now.spawns.isTracked(into.uuid) || now.spawns.isTracked(from.uuid)) return
        now.ground.merged(from.uuid, from.origin, into.uuid)
        taking(from, work)
    }

    @JvmStatic
    fun merging(into: ExperienceOrb, from: ExperienceOrb, work: Runnable) {
        val now = ItemWatch.at(into.level()) ?: return work.run()
        now.orbs.merged(from.seen(), into.seen())
        taking(from, work)
    }

    /**
     * Somebody touches [orb], and [work] gives it to them.
     */
    @JvmStatic
    fun touching(orb: ExperienceOrb, work: Runnable) {
        if (!orb.isFrozen) taking(orb, work)
    }

    /**
     * [work] gives [entity], an orb or an arrow, to whoever touches it.
     */
    @JvmStatic
    fun taking(entity: Entity, work: Runnable) {
        if (!ModTicks.here) return work.run()
        val before = taken
        taken = entity
        takenCount = 0
        try {
            work.run()
        } finally {
            taken = before
        }
    }

    @JvmStatic
    fun picked(orb: ExperienceOrb, player: Player) {
        ItemWatch.at(orb.level())?.orbs?.picked(orb.seen(), player.uuid)
    }

    @JvmStatic
    fun picked(arrow: AbstractArrow, player: Player) {
        val now = ItemWatch.at(arrow.level()) ?: return
        if (player !is ServerPlayer) return
        // Those only creative players can take were never anybody's
        if (arrow.pickup == AbstractArrow.Pickup.ALLOWED) now.projectiles.picked(
            projectile = arrow.uuid,
            at = arrow.origin,
            item = arrow.thrownItem ?: return,
            player = now.pockets(player),
        )
        now.hands.changed(now.pockets(player))
    }

    /**
     * [piglin] keeps [gold] and throws [goods] back.
     */
    @JvmStatic
    fun bartered(piglin: Piglin, gold: ItemStack, goods: List<ItemStack>) {
        ItemWatch.at(piglin.level())?.ground?.bartered(
            piglin = piglin.uuid,
            at = piglin.cell,
            input = gold.takeIf { !it.isEmpty }?.goods(),
            outcome = goods.totals(),
        )
    }

    private fun dropped(item: ItemEntity) {
        val now = ItemWatch.at(item.level()) ?: return
        if (item.item.isEmpty) return
        if (!now.spawns.isSelfManagedSpawn) now.explain(item)
        val thrown = item.thrower is Player
        if (CommandRun.current != null && !thrown) unsure += item else now.ground.appeared(item.seen())
    }

    // Whose it was, if the game does not say
    private fun ItemCapture.explain(item: ItemEntity) {
        dying?.takeIf { !it.told }?.let { death ->
            death.told = true
            hulls.died(hull(death.entity), death.entity.killer)
        }
        (dropper ?: item.thrower)?.let { return letGo(it, item) }
        val click = Acting.main as? Act.Using ?: return
        if (!popping || apart || click.at == null) return
        val at = click.player.level().cell(click.at)
        released(HolderId.Block(at), click.player, item)
    }

    private fun ItemCapture.letGo(from: Entity, item: ItemEntity) {
        val holder = HolderId.Entity(from.uuid)
        when {
            from is Player || from is FallingBlockEntity || from === dying?.entity -> Unit
            from is ItemFrame && !from.isRemoved -> {
                val goods = item.item.goods()
                material.adjust(holder, goods.key, -goods.count)
                ground.letGo(item.uuid, holder, by = HitActor.of(from.uuid) ?: holder)
            }
            from.dropsSelf -> Unit
            from is Shearable && from.isClicked -> released(holder, Acting.player, item)
            else -> ground.letGo(item.uuid, holder, made = from.made(item.item))
        }
    }

    private fun ItemCapture.released(from: HolderId, by: ServerPlayer?, item: ItemEntity) {
        val at = (from as? HolderId.Block)?.pos ?: item.cell
        val deed = Deed(
            cause = if (by != null) CauseKind.PLAYER_ACTION else CauseKind.NATURAL,
            by = by?.let { HolderId.Player(it.uuid) },
            at = at,
        )
        material.releasing(deed, listOf(BlockRelease(from, at, item.item.goods().totals())))
    }

    private fun shot(projectile: Projectile) {
        val now = ItemWatch.at(projectile.level()) ?: return
        val item = projectile.thrownItem ?: return
        when (val owner = projectile.owner) {
            is ServerPlayer -> now.projectiles.shot(
                projectile = projectile.uuid,
                at = projectile.origin,
                item = item,
                shooter = now.pockets(owner),
            )
            null -> now.projectiles.dispensed(projectile.uuid, projectile.origin, item)
        }
    }

    private fun placed(entity: Entity) {
        val now = ItemWatch.at(entity.level(), LoggingSettings::entities) ?: return
        val click = Acting.main as? Act.Using ?: return now.hulls.dispensed(now.hull(entity))
        if (entity.asItem === click.item) {
            now.hulls.placed(now.hull(entity), now.pockets(click.player), click.stack.copyWithCount(1).goods().key)
        }
    }

    private fun ItemEntity.seen(): GroundCapture.Pile {
        val more = this as ItemEntityAccess
        return GroundCapture.Pile(
            uuid = uuid,
            at = origin,
            goods = item.goods(),
            thrower = thrower?.takeIf { it is Player }?.uuid,
            owner = more.`tracel$target`(),
            isFake = more.`tracel$pickupDelay`() == FAKE_DELAY,
        )
    }

    private fun ExperienceOrb.seen() = OrbCapture.Orb(uuid, origin, value.toLong())

    private val ItemEntity.thrower: Entity?
        get() = (this as ItemEntityAccess).`tracel$thrower`()?.getEntity(level(), Entity::class.java)

    private val Entity.killer: HolderId?
        get() = (this as? LivingEntity)?.lastHurtByPlayer?.let { HolderId.Player(it.uuid) } ?: HitActor.of(uuid)

    private val Entity.isInVoid: Boolean get() = y < level().minY - VOID

    // Shears work by hand and out of a dispenser
    private val Entity.isClicked: Boolean
        get() = when (val act = Acting.main) {
            is Act.Touching -> act.entity === this && !act.hits
            is Act.Dispensing -> true
            else -> false
        }
}

private val Entity.isFrozen: Boolean get() = RollbackWatch.frozen(HolderId.ItemEntity(uuid))

private fun Entity.made(stack: ItemStack): Boolean =
    this is Mob && carriedSlots() == null && !stack.has(DataComponents.EQUIPPABLE) &&
            !ItemStack.isSameItemSameComponents(mainHandItem, stack)
