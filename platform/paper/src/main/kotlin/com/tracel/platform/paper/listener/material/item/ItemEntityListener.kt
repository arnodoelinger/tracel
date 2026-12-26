package com.tracel.platform.paper.listener.material.item

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.platform.common.capture.blame.HitActor
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.items.GroundCapture
import com.tracel.platform.common.capture.material.drop.FramePop
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.paper.bukkit.bridge.entity.damageBlame
import com.tracel.platform.paper.bukkit.bridge.entity.of
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.item.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.ledger.entity.toCargoHolderId
import com.tracel.platform.paper.bukkit.world.toPlace
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.items.goods
import com.tracel.platform.paper.cartridges.entity.dropsManagedCargo
import com.tracel.platform.paper.listener.TracelListener
import io.papermc.paper.datacomponent.DataComponentTypes
import org.bukkit.entity.*
import org.bukkit.event.block.BlockShearEntityEvent
import org.bukkit.event.entity.*
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.player.PlayerShearEntityEvent
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack

/**
 * Ground item entity listener: spawn, pickup, merge, despawn, and removals with no dedicated event
 * (blast, lava, cactus, void, `/kill`).
 */
class ItemEntityListener(
    capture: EventCapture,
    private val ground: GroundCapture,
    private val framePops: FramePop,
    private val redstoneTriggers: RedstoneTrigger,
    private val selfManagedSpawns: SpawnGuard,
    private val frozen: FreezeGuard,
) : TracelListener(capture) {
    @Observes
    fun onShear(event: PlayerShearEntityEvent) = ground.sheared(event.entity.uniqueId)

    @Observes
    fun onDispenserShear(event: BlockShearEntityEvent) = ground.sheared(event.entity.uniqueId)

    @Observes
    fun onSpawn(event: ItemSpawnEvent) {
        val item = event.entity
        ground.appeared(
            GroundCapture.Pile(
                uuid = item.uniqueId,
                at = item.place,
                goods = item.itemStack.goods(),
                thrower = item.thrower,
                owner = item.owner,
                isFake = item.pickupDelay == FAKE_ITEM_DELAY,
            )
        )
    }

    @Observes
    fun onPickup(event: EntityPickupItemEvent) {
        val item = event.item
        val goods = item.itemStack.goods()
        val taken = goods.count - event.remaining
        val emptied = event.remaining <= 0
        val taker = event.entity
        if (taker is Player) ground.picked(
            pile = item.uniqueId,
            at = item.place,
            goods = goods,
            many = taken,
            player = taker.pockets(),
            emptied = emptied,
        ) else ground.pickedByMob(
            pile = item.uniqueId,
            at = item.place,
            goods = goods,
            many = taken,
            mob = taker.uniqueId,
            emptied = emptied,
        )
    }

    @Observes
    fun onDespawn(event: ItemDespawnEvent) = ground.despawned(event.entity.uniqueId, event.entity.place)

    @Observes(priority = Priority.HIGH)
    fun onMergeCancel(event: ItemMergeEvent) {
        if (selfManagedSpawns isTracked event.entity.uniqueId ||
            selfManagedSpawns isTracked event.target.uniqueId
        ) {
            event.isCancelled = true
        }
    }

    @Observes
    fun onMerge(event: ItemMergeEvent) = ground.merged(event.entity.uniqueId, event.entity.place, event.target.uniqueId)

    @Observes(priority = Priority.HIGHEST)
    fun holdPickupWhileRestoring(event: InventoryPickupItemEvent) {
        val destination = event.inventory.toHolderId() ?: return
        if (frozen isFrozen destination ||
            frozen.isFrozen(HolderId.ItemEntity(event.item.uniqueId))
        ) {
            event.isCancelled = true
        }
    }

    @Observes
    fun onHopperPickup(event: InventoryPickupItemEvent) {
        val destination = event.inventory.toHolderId() ?: return
        val item = event.item
        val goods = item.itemStack.clone().goods()
        val at = item.place
        later(event.inventory.location ?: item.location) {
            val remaining = if (item.isValid) item.itemStack.amount.toLong() else 0L
            ground.sucked(
                pile = item.uniqueId,
                at = at,
                goods = goods,
                many = goods.count - remaining,
                into = destination,
            )
        }
    }

    @Observes(priority = Priority.HIGH)
    fun onEntityDrop(event: EntityDropItemEvent) {
        val entity = event.entity
        if (entity is Player) return
        val holder = entity.toCargoHolderId()
        if (entity is ItemFrame && entity.isValid) {
            val stack = event.itemDrop.itemStack
            material.adjust(holder, stack.toItemKey(), -stack.amount.toLong())
            ground.letGo(event.itemDrop.uniqueId, holder, by = HitActor.of(entity) ?: holder)
            return
        }
        if (entity.dropsManagedCargo() || entity is FallingBlock || ground.isSheared(entity.uniqueId)) return
        ground.letGo(event.itemDrop.uniqueId, holder, made = entity.made(event.itemDrop.itemStack))
    }

    @Observes
    fun onFrameHit(event: EntityDamageEvent) {
        val frame = event.entity as? ItemFrame ?: return
        if (frame.isFixed || frame.isInvulnerable) return
        val stack = frame.item
        if (stack.type.isAir) return
        framePops.expect(
            FramePop.Pop(
                holder = frame.toCargoHolderId(),
                by = redstoneTriggers.damageBlame(event).who,
                at = frame.place,
                key = stack.toItemKey(),
            )
        )
    }

    @Observes
    fun onBarter(event: PiglinBarterEvent) {
        val piglin = event.entity
        val input = event.input
        ground.bartered(
            piglin = piglin.uniqueId,
            at = piglin.toBlockPos(),
            input = input.takeIf { !it.type.isAir && it.amount > 0 }?.goods(),
            outcome = event.outcome.toItemTotals(),
        )
    }

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val item = event.entity as? Item ?: return
        val sink = sinkFor(event.cause)
        // Gone, merged, picked up by a hopper or unloaded: the tracked set only ever grew
        if (sink != null) ground.perished(item.uniqueId, sink)
        else if (event.cause != EntityRemoveEvent.Cause.UNLOAD) selfManagedSpawns.forget(item.uniqueId)
    }

    // TODO: improve this
    private fun sinkFor(cause: EntityRemoveEvent.Cause): SinkKind? = when (cause) {
        EntityRemoveEvent.Cause.EXPLODE,
        EntityRemoveEvent.Cause.HIT,
        EntityRemoveEvent.Cause.ENTER_BLOCK,
        EntityRemoveEvent.Cause.OUT_OF_WORLD,
        EntityRemoveEvent.Cause.DEATH,
            -> SinkKind.HAZARD

        EntityRemoveEvent.Cause.DISCARD -> SinkKind.UNATTRIBUTED

        else -> null
    }

    private val Entity.place: Place get() = checkNotNull(location.toPlace())

    companion {
        private const val FAKE_ITEM_DELAY = 32767
    }
}

@Suppress("UnstableApiUsage")
private fun Entity.made(stack: ItemStack): Boolean =
    this is Mob && this !is InventoryHolder && !stack.hasData(DataComponentTypes.EQUIPPABLE) &&
            !equipment.itemInMainHand.isSimilar(stack)
