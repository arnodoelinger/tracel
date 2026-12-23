package com.tracel.platform.paper.listener.material.item

import com.tracel.annotations.Observes
import com.tracel.annotations.Priority
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.HolderDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.item.ItemKey
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.platform.paper.bukkit.bridge.entity.HitActor
import com.tracel.platform.paper.bukkit.bridge.entity.damageBlame
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.command.CommandRun
import com.tracel.platform.paper.bukkit.item.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.item.totalsOf
import com.tracel.platform.paper.bukkit.ledger.entity.toCargoHolderId
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.entity.dropsManagedCargo
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.drop.BlockDrop
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.drop.BlockReleaseQueue
import com.tracel.platform.paper.listener.support.drop.ContainerDrop
import com.tracel.platform.paper.listener.support.drop.CraftDrop
import com.tracel.platform.paper.listener.support.drop.HullDrop
import com.tracel.platform.paper.listener.support.flow.CREATIVE_SINK
import com.tracel.platform.paper.listener.support.flow.CREATIVE_SOURCE
import com.tracel.platform.paper.listener.support.flow.DESTROYED_SINK
import com.tracel.platform.paper.listener.support.flow.isLedgeredHolder
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.listener.support.guard.SpawnGuard
import com.tracel.platform.paper.listener.support.redstone.RedstoneTrigger
import com.tracel.platform.paper.util.concurrent.tickMap
import com.tracel.platform.paper.util.concurrent.tickSet
import com.tracel.platform.paper.util.whereabouts.GroundWhereabouts
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.Item
import org.bukkit.entity.ItemFrame
import org.bukkit.entity.Player
import org.bukkit.event.block.BlockShearEntityEvent
import org.bukkit.event.entity.*
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.player.PlayerFishEvent
import org.bukkit.event.player.PlayerPickupArrowEvent
import org.bukkit.event.player.PlayerShearEntityEvent
import org.bukkit.inventory.ItemStack
import java.util.*
import java.util.concurrent.atomic.AtomicLong

/**
 * Ground item entity listener: spawn, pickup, merge, despawn, and removals with no dedicated event
 * (blast, lava, cactus, void, `/kill`).
 */
class ItemEntityListener(
    capture: EventCapture,
    private val redstoneTriggers: RedstoneTrigger,
    private val groundWhereabouts: GroundWhereabouts,
    private val selfManagedSpawns: SpawnGuard,
    private val frozen: FreezeGuard,
    private val blockDrops: BlockDrop,
    private val hullDrops: HullDrop,
    private val blockReleases: BlockReleaseQueue,
) : TracelListener(capture) {
    private val pendingDrops = tickMap<UUID, HolderId>(PENDING_DROP_TICKS)
    private val dropBlame = tickMap<UUID, HolderId>(PENDING_DROP_TICKS)
    private val sheared = tickSet<UUID>(SHEAR_DROP_TICKS)
    private val framePops = tickMap<Long, FramePop>(SHEAR_DROP_TICKS)
    private val nextPop = AtomicLong()

    private data class FramePop(
        val world: UUID,
        val at: Location,
        val holder: HolderId,
        val key: ItemKey,
        val by: HolderId?
    )

    private class Spawned(
        val item: Item,
        val itemKey: ItemKey,
        val qty: Long,
        val ground: HolderId.ItemEntity,
        val epochMillis: Long,
    )

    @Observes
    fun onShear(event: PlayerShearEntityEvent) {
        sheared.mark(event.entity.uniqueId)
    }

    @Observes
    fun onDispenserShear(event: BlockShearEntityEvent) {
        sheared.mark(event.entity.uniqueId)
    }

    @Observes
    fun onSpawn(event: ItemSpawnEvent) {
        if (selfManagedSpawns.isSelfManagedSpawn) return
        // Restore emptying a container dumps stacks as spawns; minting them dupes the ledger move
        if (restoring) return
        val item = event.entity
        val spawn = Spawned(
            item = item,
            itemKey = item.itemStack.toItemKey(),
            qty = item.itemStack.amount.toLong(),
            ground = HolderId.ItemEntity(item.uniqueId),
            epochMillis = System.currentTimeMillis(),
        )
        val run = CommandRun.current
        if (run != null && item.thrower == null) {
            // Never real
            if (item.pickupDelay == FAKE_ITEM_DELAY) return
            // What did not fit, addressed by the game to whom it was meant for
            if (item.owner != null) return material.spilled(run, spawn.ground, item.itemStack.totalsOf(spawn.qty), item.toBlockPos())
        }
        if (creditedDrop(spawn) || framePop(spawn) || hullDrop(spawn) || blockDrop(spawn)) return
        val thrower = item.thrower
        if (thrower == null) naturalSpawn(spawn) else thrownSpawn(spawn, thrower)
    }

    @Observes
    fun onPickup(event: EntityPickupItemEvent) {
        val item = event.item
        val tracked = selfManagedSpawns isTracked item.uniqueId
        if (event.remaining <= 0) selfManagedSpawns.forget(item.uniqueId)

        // Undo of pickup needs the floor coordinate
        groundWhereabouts.remember(item)
        val player = event.entity as? Player
        if (player == null) {
            // Mob pickup
            val taken = (item.itemStack.amount - event.remaining).toLong()
            if (taken > 0) {
                movedStack(
                    CauseKind.NATURAL,
                    null,
                    item.itemStack,
                    taken,
                    HolderId.ItemEntity(item.uniqueId),
                    HolderId.Entity(event.entity.uniqueId)
                )
            }
            return
        }
        val pickedUp = (item.itemStack.amount - event.remaining).toLong()
        if (pickedUp <= 0) return

        val groundHolder = HolderId.ItemEntity(item.uniqueId)
        val playerHolder = HolderId.Player(player.uniqueId)

        if (!player.isLedgeredHolder() && !tracked) {
            movedStack(
                CauseKind.PLAYER_ACTION,
                playerHolder,
                item.itemStack,
                pickedUp,
                groundHolder,
                CREATIVE_SINK,
                at = item.location
            )
            return
        }

        for ([key, amount] in item.itemStack.totalsOf(pickedUp)) material.adjust(playerHolder, key, amount)
        movedStack(
            CauseKind.PLAYER_ACTION,
            playerHolder,
            item.itemStack,
            pickedUp,
            groundHolder,
            playerHolder,
            at = item.location
        )
    }

    @Observes
    fun onDespawn(event: ItemDespawnEvent) {
        selfManagedSpawns.forget(event.entity.uniqueId)

        // Coordinate only needed when the pile is gone; dying is rarer than spawn
        groundWhereabouts.remember(event.entity)
        material.released(
            cause = CauseKind.NATURAL,
            causedBy = null,
            from = HolderId.ItemEntity(event.entity.uniqueId),
            to = HolderId.Sink(SinkKind.DESPAWN),
        )
    }

    @Observes(priority = Priority.HIGH)
    fun onMergeCancel(event: ItemMergeEvent) {
        if (selfManagedSpawns isTracked event.entity.uniqueId ||
            selfManagedSpawns isTracked event.target.uniqueId
        ) {
            event.isCancelled = true
        }
    }

    @Observes
    fun onMerge(event: ItemMergeEvent) {
        selfManagedSpawns.forget(event.entity.uniqueId)
        groundWhereabouts.remember(event.entity)
        material.released(
            cause = CauseKind.NATURAL,
            causedBy = null,
            from = HolderId.ItemEntity(event.entity.uniqueId),
            to = HolderId.ItemEntity(event.target.uniqueId),
        )
    }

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
        groundWhereabouts.remember(item)
        val stack = item.itemStack.clone()
        val before = stack.amount.toLong()
        val at = event.inventory.location ?: item.location

        later(at) {
            val remaining = if (item.isValid) item.itemStack.amount.toLong() else 0L
            val taken = before - remaining
            if (taken <= 0L) return@later
            for ([key, amount] in stack.totalsOf(taken)) material.adjust(destination, key, amount)
            movedStack(CauseKind.HOPPER, null, stack, taken, HolderId.ItemEntity(item.uniqueId), destination)
        }
    }

    @Observes(priority = Priority.HIGH)
    fun onEntityDrop(event: EntityDropItemEvent) {
        val entity = event.entity
        if (entity is Player) return
        if (entity is ItemFrame && entity.isValid) {
            val holder = entity.toCargoHolderId()
            val stack = event.itemDrop.itemStack
            material.adjust(holder, stack.toItemKey(), -stack.amount.toLong())
            pendingDrops.put(event.itemDrop.uniqueId, holder)
            HitActor.of(entity)?.let { dropBlame.put(event.itemDrop.uniqueId, it) }
            return
        }
        if (entity.dropsManagedCargo()) return
        if (entity.uniqueId in sheared) return
        if (entity is FallingBlock) return
        pendingDrops.put(event.itemDrop.uniqueId, HolderId.Entity(event.entity.uniqueId))
    }

    @Observes
    fun onFrameHit(event: EntityDamageEvent) {
        val frame = event.entity as? ItemFrame ?: return
        if (frame.isFixed || frame.isInvulnerable) return
        val stack = frame.item
        if (stack.type.isAir) return
        val world = frame.world.uid
        framePops.put(
            nextPop.incrementAndGet(),
            FramePop(world, frame.location, frame.toCargoHolderId(), stack.toItemKey(), redstoneTriggers.damageBlame(event).who)
        )
    }

    @Observes
    fun onFish(event: PlayerFishEvent) {
        if (event.state != PlayerFishEvent.State.CAUGHT_FISH) return
        val player = event.player
        material.scheduleReconcile(player)
    }

    @Observes
    fun onBarter(event: PiglinBarterEvent) {
        val piglin = event.entity
        val holder = HolderId.Entity(piglin.uniqueId)
        val at = piglin.location
        val input = event.input
        if (!input.type.isAir && input.amount > 0) {
            material.adjust(holder, input.toItemKey(), -input.amount.toLong())
            material.moved(
                cause = CauseKind.NATURAL,
                causedBy = null,
                itemKey = input.toItemKey(),
                from = holder,
                to = DESTROYED_SINK,
                quantity = input.amount.toLong()
            )
        }
        val outcome = event.outcome.toItemTotals()
        if (outcome.isEmpty()) return
        material.releasing(
            releases = listOf(BlockRelease(holder, at.world, at.blockX, at.blockY, at.blockZ, outcome)),
            cause = CauseKind.NATURAL,
            causedBy = null,
            at = piglin.toBlockPos(),
        )
    }

    @Observes
    fun onPickupArrow(event: PlayerPickupArrowEvent) {
        val player = event.player
        material.scheduleReconcile(player)
    }

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveEvent) {
        val item = event.entity as? Item ?: return

        // Gone, merged, picked up by a hopper or unloaded: the tracked set only ever grew
        if (event.cause != EntityRemoveEvent.Cause.UNLOAD) selfManagedSpawns.forget(item.uniqueId)
        if (restoring) return
        val sink = sinkFor(event.cause) ?: return
        material.released(
            cause = CauseKind.NATURAL,
            causedBy = null,
            from = HolderId.ItemEntity(item.uniqueId),
            to = HolderId.Sink(sink)
        )
    }

    private fun creditedDrop(spawn: Spawned): Boolean {
        val id = spawn.item.uniqueId
        val credited = pendingDrops.remove(id) ?: return false
        creditDrop(
            credited,
            spawn.itemKey,
            spawn.qty,
            spawn.ground,
            spawn.epochMillis,
            spawn.item.location,
            dropBlame.remove(id) ?: credited
        )
        return true
    }

    private fun framePop(spawn: Spawned): Boolean {
        (val holder, val by) = takeFramePop(spawn.item.location, spawn.itemKey) ?: return false
        material.adjust(holder, spawn.itemKey, -spawn.qty)
        creditDrop(
            holder,
            spawn.itemKey,
            spawn.qty,
            spawn.ground,
            spawn.epochMillis,
            spawn.item.location,
            by ?: holder
        )
        return true
    }

    private fun hullDrop(spawn: Spawned): Boolean {
        (val holder, val by) = hullDrops.take(spawn.item.location, spawn.itemKey) ?: return false
        // Same PlacedEntity lot
        selfManagedSpawns.track(spawn.item.uniqueId)
        moveToGround(
            spawn,
            from = holder,
            cause = when (by) {
                is HolderId.Player -> CauseKind.PLAYER_ACTION
                is HolderId.Block -> CauseKind.DISPENSER
                else -> CauseKind.ENTITY_ACTION
            },
            causedBy = by,
        )
        return true
    }

    private fun blockDrop(spawn: Spawned): Boolean {
        if (spawn.item.thrower != null) return false
        val loc = spawn.item.location
        val window = blockDrops.nearestToken(loc.world, loc.x, loc.y, loc.z) ?: return false
        // Track before the 4-tick claim. Merge in that window kills the correlator UUID
        selfManagedSpawns.track(spawn.item.uniqueId)
        blockReleases.hold(spawn.ground, window)
        deferToDropClaim(loc.clone(), spawn.itemKey, spawn.qty, spawn.ground, spawn.epochMillis, window)
        return true
    }

    private fun naturalSpawn(spawn: Spawned) {
        for ([key, amount] in spawn.item.itemStack.totalsOf(spawn.qty)) material.single(
            CauseKind.NATURAL,
            null,
            key,
            spawn.ground,
            amount,
            spawn.epochMillis
        )
    }

    private fun thrownSpawn(spawn: Spawned, thrower: UUID) {
        val outOf = ContainerDrop.take(thrower, spawn.itemKey)
        if (outOf != null) {
            material.adjust(outOf, spawn.itemKey, -spawn.qty)
            moveToGround(spawn, outOf, CauseKind.PLAYER_ACTION, HolderId.Player(thrower))
            return
        }
        if (CraftDrop.expecting(thrower)) {
            CraftDrop.add(thrower, CraftDrop.Thrown(spawn.ground, spawn.itemKey, spawn.qty))
            return
        }

        val stack = spawn.item.itemStack
        val player = HolderId.Player(thrower)
        val unledgered = Bukkit.getPlayer(thrower)?.isLedgeredHolder() == false
        // Bypass of diff(); without adjust a later click compares against a stale pre-drop snapshot
        if (!unledgered) for ([key, amount] in stack.totalsOf(spawn.qty)) material.adjust(player, key, -amount)
        movedStack(
            CauseKind.PLAYER_ACTION,
            player,
            stack,
            spawn.qty,
            if (unledgered) CREATIVE_SOURCE else player,
            spawn.ground,
            spawn.epochMillis,
            spawn.item.location
        )
    }

    private fun moveToGround(spawn: Spawned, from: HolderId, cause: CauseKind, causedBy: HolderId?) {
        material.positioned(
            cause = cause,
            causedBy = causedBy,
            at = spawn.item.location,
            deltas = listOf(
                HolderDelta(from, spawn.itemKey, -spawn.qty),
                HolderDelta(spawn.ground, spawn.itemKey, spawn.qty),
            ),
            epochMillis = spawn.epochMillis,
            mintShortfallAt = from,
        )
    }

    private fun deferToDropClaim(
        spawnedAt: Location,
        itemKey: ItemKey,
        qty: Long,
        groundHolder: HolderId.ItemEntity,
        epochMillis: Long,
        window: Long,
    ) {
        later(spawnedAt, DROP_CLAIM_DELAY_TICKS) {
            try {
                val claimed = blockDrops.claim(spawnedAt.world, spawnedAt.x, spawnedAt.y, spawnedAt.z, itemKey, qty, groundHolder)
                val unclaimed = qty - claimed
                if (unclaimed > 0) material.single(CauseKind.NATURAL, null, itemKey, groundHolder, unclaimed, epochMillis)
            } finally {
                blockReleases.claimed(window)
            }
        }
    }

    private fun takeFramePop(at: Location, key: ItemKey): FramePop? {
        val world = at.world?.uid ?: return null
        var best: Pair<Long, FramePop>? = null
        var bestDist = FRAME_POP_RADIUS * FRAME_POP_RADIUS
        framePops.forEachFresh { id, pop ->
            if (pop.world != world || pop.key != key) return@forEachFresh
            val d = pop.at.distanceSquared(at)
            if (d <= bestDist) {
                bestDist = d
                best = id to pop
            }
        }
        return best?.let { [id, pop] -> framePops.remove(id); pop }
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

        EntityRemoveEvent.Cause.DESPAWN,
        EntityRemoveEvent.Cause.PLUGIN,
        EntityRemoveEvent.Cause.PICKUP,
        EntityRemoveEvent.Cause.MERGE,
        EntityRemoveEvent.Cause.UNLOAD,
        EntityRemoveEvent.Cause.PLAYER_QUIT,
        EntityRemoveEvent.Cause.TRANSFORMATION,
        EntityRemoveEvent.Cause.DROP,
            -> null
    }

    private fun movedStack(
        cause: CauseKind,
        causedBy: HolderId?,
        stack: ItemStack,
        quantity: Long,
        from: HolderId,
        to: HolderId,
        epochMillis: Long = System.currentTimeMillis(),
        at: Location? = null,
    ) {
        val where = at?.takeIf { causedBy is HolderId.Player }
            ?.let { BlockPos(WorldId(it.world.uid), it.blockX, it.blockY, it.blockZ) }
        for ([key, amount] in stack.totalsOf(quantity)) {
            material.moved(
                cause = cause,
                causedBy = causedBy,
                itemKey = key,
                from = from,
                to = to,
                quantity = amount,
                epochMillis = epochMillis,
                at = where
            )
        }
    }

    private fun creditDrop(
        from: HolderId,
        itemKey: ItemKey,
        qty: Long,
        ground: HolderId,
        epochMillis: Long,
        at: Location,
        causedBy: HolderId = from,
    ) = material.positioned(
        cause = if (causedBy is HolderId.Player) CauseKind.PLAYER_ACTION else CauseKind.ENTITY_ACTION,
        causedBy = causedBy,
        at = at,
        deltas = listOf(HolderDelta(from, itemKey, -qty), HolderDelta(ground, itemKey, qty)),
        epochMillis = epochMillis,
        mintShortfallAt = from,
    )

    companion {
        private const val DROP_CLAIM_DELAY_TICKS = 4L
        private const val FAKE_ITEM_DELAY = 32767
        private const val SHEAR_DROP_TICKS = 20L
        private const val PENDING_DROP_TICKS = 100L
        private const val FRAME_POP_RADIUS = 1.5
    }
}
