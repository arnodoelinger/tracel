package com.tracel.platform.paper.bukkit.rollback.material.holder

import com.tracel.annotations.Unstable
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.ApplyResult
import com.tracel.model.rollback.Spill
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.inventory.BREWING_FUEL
import com.tracel.platform.paper.bukkit.inventory.BREWING_FUEL_CHARGES
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.bukkit.ledger.resyncCargo
import com.tracel.platform.paper.bukkit.rollback.material.cargo.*
import com.tracel.platform.paper.bukkit.rollback.material.item.*
import com.tracel.platform.paper.bukkit.rollback.material.spill.spillInRegion
import com.tracel.platform.paper.bukkit.world.worldOf
import com.tracel.platform.paper.rollback.MaterialRestorer
import com.tracel.platform.paper.util.runtime.Tried
import io.papermc.paper.block.TileStateInventoryHolder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.bukkit.Location
import org.bukkit.block.*
import org.bukkit.inventory.InventoryHolder
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

private val NOT_A_CONTAINER_FAILURE = ApplyResult.Failed(NOT_A_CONTAINER)

private const val NOT_A_CONTAINER = "block is no longer a container"

/**
 * Applies [deltas] to whatever container lives at [holder].
 */
@Unstable
internal suspend fun MaterialRestorer.applyToContainer(
    holder: HolderId.Block,
    deltas: Map<ItemKey, Long>,
    forms: Map<ItemKey, ByteArray>,
    sink: MutableCollection<Spill>,
    asOf: Long? = null,
    worn: WornStacks? = null,
): ApplyResult.Failed? {
    suspend fun fill(): ApplyResult.Failed? = withContext(services.schedulers.region(holder)) {
        val world = worldOf(holder.world) ?: return@withContext ApplyResult.Failed("world is not loaded")
        val block = world.getBlockAt(holder.x, holder.y, holder.z)
        val state = block.getState(false)
        val at = Location(world, holder.x + 0.5, holder.y + 1.0, holder.z + 0.5)
        val moves = Moves()

        if (state is Campfire) {
            applyCampfire(state, deltas, forms, moves)
            block.resyncCargo()
            spillInRegion(holder, moves, world, at, sink)
            services.capturing.differ.rebaseline(holder, Array(state.size) { state.getItem(it) }.toItemTotals())
            return@withContext moves.failure()
        }

        if (state is Jukebox) {
            applyJukebox(state, deltas, forms, moves)
            spillInRegion(holder, moves, world, at, sink)
            syncCargoFlags(state)
            services.capturing.differ.rebaseline(holder, state.inventory.toItemTotals())
            return@withContext moves.failure()
        }

        if (state is Lectern) {
            val openAt = applyLectern(state, deltas, forms, moves)
            spillInRegion(holder, moves, world, at, sink)
            syncCargoFlags(state)
            if (openAt != null) runCatching { (block.getState(false) as? Lectern)?.page = openAt }.orLog(Tried.BLOCK)
            services.capturing.differ.rebaseline(holder, state.inventory.toItemTotals())
            return@withContext moves.failure()
        }

        if (state is ChiseledBookshelf) {
            val preferredSlots = asOf?.let { layoutFor(holder, it) }.orEmpty()
            applyBookshelf(state, deltas, forms, moves, preferredSlots)
            spillInRegion(holder, moves, world, at, sink)
            runCatching { state.lastInteractedSlot = -1 }.orLog(Tried.ITEMS)
            services.capturing.differ.rebaseline(holder, state.inventory.toItemTotals())
            return@withContext moves.failure()
        }

        val inventory = (state as? TileStateInventoryHolder)?.inventory
            ?: (state as? InventoryHolder)?.inventory
            ?: return@withContext NOT_A_CONTAINER_FAILURE

        val layout = asOf?.let { layoutFor(holder, it) }.orEmpty()
        for ([itemKey, delta] in deltas) {
            applyDelta(itemKey, delta, forms[itemKey], moves, inventory, layout.slotsOf(itemKey), worn)
        }
        if (state is BrewingStand && deltas.any { [key, delta] -> key.material == "BLAZE_POWDER" && delta > 0L }) primeBrewingStandFuel(
            state
        )
        spillInRegion(holder, moves, world, at, sink)
        syncCargoFlags(state)
        services.capturing.differ.rebaseline(holder, inventory.toItemTotals())
        moves.failure()
    }

    val first = fill()
    if (first !== NOT_A_CONTAINER_FAILURE) return first

    // The block rollback already finished
    return withContext(services.schedulers.region(holder)) {
        val world = worldOf(holder.world) ?: return@withContext first
        val moves = Moves()
        for ([itemKey, delta] in deltas) {
            if (delta <= 0L) continue
            var left = delta
            val carried = worn?.takeIf { WornStacks.wears(itemKey) }
            while (carried != null && left > 0L) {
                val real = carried.next(itemKey) ?: break
                val give = minOf(left, real.amount.toLong())
                for (stack in stacksOf(give, real)) moves.overflow += itemKey to stack
                left -= give
            }
            val template = stackFor(itemKey, 1, forms[itemKey]) ?: continue
            for (stack in stacksOf(left, template)) moves.overflow += itemKey to stack
        }
        if (moves.overflow.isEmpty()) return@withContext first
        spillInRegion(holder, moves, world, Location(world, holder.x + 0.5, holder.y + 1.0, holder.z + 0.5), sink)
        ApplyResult.Failed("$NOT_A_CONTAINER; what it was owed was dropped on the ground there")
    }
}

/**
 * Where [holder]'s stacks sat at [asOf].
 */
internal suspend fun MaterialRestorer.layoutFor(holder: HolderId, asOf: Long): Map<Int, Pair<ItemKey, Long>>? {
    currentCoroutineContext()[Layouts]?.takeIf { it.asOf == asOf && holder in it.byHolder }?.let { return it.byHolder[holder] }
    return services.storage.containerSlots.layoutAt(holder, asOf) ?: services.storage.containerSlots.layoutAt(holder, Long.MAX_VALUE)
}

/**
 * The slots of this layout that held [itemKey], with how many each held.
 */
internal fun Map<Int, Pair<ItemKey, Long>>.slotsOf(itemKey: ItemKey): Map<Int, Long> =
    filterValues { it.first == itemKey }.mapValues { it.value.second }

/**
 * Layouts read before the hop onto a region or entity thread.
 */
internal class Layouts(
    val asOf: Long,
    val byHolder: Map<HolderId, Map<Int, Pair<ItemKey, Long>>?>,
) : AbstractCoroutineContextElement(Layouts) {
    companion object Key : CoroutineContext.Key<Layouts>
}

/**
 * [layoutFor] of all of [holders] at once, off the region thread, ready for [Layouts]
 * to carry across the hop.
 */
internal suspend fun MaterialRestorer.layoutsFor(holders: Collection<HolderId>, asOf: Long?): CoroutineContext {
    if (asOf == null || holders.isEmpty()) return EmptyCoroutineContext
    val list = holders.toList()
    val found = coroutineScope { list.map { async { layoutFor(it, asOf) } }.awaitAll() }
    return Layouts(asOf, list.zip(found).toMap())
}

private fun primeBrewingStandFuel(state: BrewingStand) {
    if (state.fuelLevel > 0) return
    if (state.inventory.fuel?.type != BREWING_FUEL) return
    state.fuelLevel = BREWING_FUEL_CHARGES
}
