package com.tracel.platform.paper.listener.support.drop

import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.scheduler.TracelSchedulers
import com.tracel.platform.paper.bukkit.bridge.entity.remember
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.item.toItemStacks
import com.tracel.platform.paper.capture.PendingCaptures
import com.tracel.platform.paper.listener.support.flow.releaseFlows
import com.tracel.platform.paper.listener.support.guard.SpawnGuard
import com.tracel.platform.paper.util.runtime.Warnings
import com.tracel.platform.paper.util.whereabouts.GroundWhereabouts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.ExperienceOrb
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import org.bukkit.util.Vector
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.coroutines.resume

private val logger = Logger.getLogger("SelfManagedDrop")

/**
 * Drops `Tracel` spawns itself, so that whoever picks them up takes them from the right holder.
 */
internal class TrackedDrops(
    private val plugin: Plugin,
    private val schedulers: TracelSchedulers,
    private val unit: UnitOfWork,
    private val ledger: LotLedger,
    private val groundWhereabouts: GroundWhereabouts,
    private val selfManagedSpawns: SpawnGuard,
    private val differ: SnapshotDiffer,
    private val recorder: Recorder,
    private val pending: PendingCaptures,
) {
    private fun spawnAsRelease(
        itemKey: ItemKey,
        quantity: Long,
        world: World,
        location: Location
    ): List<HolderDelta> =
        itemKey.toItemStacks(quantity).map { stack -> drop(stack, itemKey, world, location) }

    fun drop(
        stack: ItemStack,
        itemKey: ItemKey,
        world: World,
        location: Location,
        still: Boolean = false,
    ): HolderDelta {
        val item = selfManagedSpawns.whileSpawning {
            if (still) world.dropItem(location, stack) { it.velocity = Vector() }
            else world.dropItemNaturally(location, stack)
        }

        // Track until pickup / rollback: blast merge swaps UUID, ledger names the dead one, diamonds stay
        selfManagedSpawns.track(item.uniqueId)
        // the vanished check asks from the global thread, blind to this region: without a hint the pile read as gone
        groundWhereabouts.remember(item)
        return HolderDelta(HolderId.ItemEntity(item.uniqueId), itemKey, stack.amount.toLong())
    }

    fun dropOrb(
        points: Long,
        itemKey: ItemKey,
        world: World,
        location: Location,
    ): HolderDelta {
        val value = points.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val orb = selfManagedSpawns.whileSpawning {
            world.spawn(location, ExperienceOrb::class.java) { it.experience = value }
        }
        selfManagedSpawns.track(orb.uniqueId)
        groundWhereabouts.remember(orb)
        return HolderDelta(HolderId.ItemEntity(orb.uniqueId), itemKey, value.toLong())
    }

    @Suppress("IfThenToElvis")
    fun release(
        deed: Deed,
        holder: HolderId,
        at: Location,
        removed: List<ItemStack>? = null,
        andThen: (suspend () -> Unit)? = null,
    ) {
        val worldId = at.world.uid
        val where = BlockPos(WorldId(worldId), at.blockX, at.blockY, at.blockZ)
        val placed = Deed(deed.cause, deed.by, where, deed.millis)
        val region = HolderId.Block(WorldId(worldId), at.blockX, at.blockY, at.blockZ)
        val physical = removed?.filter { !it.type.isAir && it.amount > 0 }

        // Flush / owed: two region ticks plus storage sit between return and write; untracked flush skips them
        pending.launch {
            try {
                val believed = unit.atomically { ledger.totalsAt(holder) }.mapValues { it.value.raw }

                // Physical truth hits the floor; ledger only sizes the mint vs move (releaseFlows)
                val keyed: List<Pair<ItemStack, ItemKey>>? =
                    physical?.map { stack -> stack to stack.toItemKey() }
                val release: Map<ItemKey, Long> = if (keyed == null) believed else {
                    val totals = mutableMapOf<ItemKey, Long>()
                    for ([stack, itemKey] in keyed) totals[itemKey] = (totals[itemKey] ?: 0L) + stack.amount
                    totals
                }
                if (release.isNotEmpty()) {
                    val spawned: List<HolderDelta> = withContext(schedulers.region(region)) {
                        val world = Bukkit.getWorld(worldId)
                        if (world == null) {
                            logger.warning("World of $holder unloaded before its contents could be respawned. The contents are lost.")
                            return@withContext emptyList()
                        }
                        // Folia: wait out the blast tick or spawned UUIDs die and rollback compensates
                        awaitRegionTicks(region, 2)
                        if (keyed != null) keyed.map { [stack, itemKey] -> drop(stack, itemKey, world, at) }
                        else believed.flatMap { [itemKey, qty] -> spawnAsRelease(itemKey, qty, world, at) }
                    }
                    val flows = releaseFlows(holder, believed, release, spawned)
                    val [mints, rest] = flows.partition { it.kind == FlowKind.MINT }
                    unit.atomically {
                        recorder.book(placed.unseen(), mints)
                        recorder.book(placed, rest)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: IllegalStateException) {
                logger.failed("Untracked material in $holder", e, Then.NOT_RECORDED, Level.FINE)
            }
            differ.forget(holder)
            andThen?.invoke()
        }
    }

    private suspend fun awaitRegionTicks(region: HolderId.Block, ticks: Long) {
        if (ticks <= 0L) return
        val world = Bukkit.getWorld(region.world.uuid) ?: return
        val loc = Location(world, region.x.toDouble(), region.y.toDouble(), region.z.toDouble())
        suspendCancellableCoroutine { cont ->
            Bukkit.getRegionScheduler().runDelayed(plugin, loc, {
                if (cont.isActive) cont.resume(Unit)
            }, ticks)
        }
    }

    fun recordAt(deed: Deed, deltas: List<HolderDelta>, giver: HolderId? = null) {
        if (deltas.isEmpty()) return
        // Owed before launch: click-then-rollback flush used to skip this write
        pending.launch {
            try {
                unit.atomically {
                    if (giver != null) {
                        val leaving = LinkedHashMap<ItemKey, Long>()
                        for ([holder, item, delta] in deltas) {
                            if (holder == giver && delta < 0L) leaving.merge(item, -delta, Long::plus)
                        }
                        val missing = recorder.topUp(deed.unseen(), giver, leaving)
                        for ([item, amount] in missing) differ.adjust(giver, item, amount)
                    }
                    recorder.record(deed, deltas)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: IllegalStateException) {
                Warnings.once(logger, "untracked:${deed.cause}:${deed.by ?: deed.at}") {
                    "Material in $deed is not on the ledger's books (${e.message}). It was not recorded, " +
                            "and a rollback cannot put back what was never written down."
                }
            }
        }
    }
}
