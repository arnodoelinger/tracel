package com.tracel.platform.common.rollback.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.blockPos
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult
import com.tracel.engine.model.rollback.ENTITY_GONE_AFTER_RESTORE
import com.tracel.engine.model.rollback.ENTITY_GONE_AT_PLAN
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.Spill
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.rollback.material.HolderRun
import com.tracel.engine.rollback.material.delivery.Round
import com.tracel.engine.rollback.world.SharedSink
import com.tracel.platform.common.api.addon.BoundHolder
import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.capture.material.LiveProjectile
import com.tracel.platform.common.history.ApiConversions
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.tick.NBT_WEIGHT
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.geometry.center
import com.tracel.platform.common.util.geometry.regionKey
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

private const val NOT_A_CONTAINER = "block is no longer a container"
private val NO_HULL = ApplyResult.Failed("entity no longer exists")
private val ELSEWHERE = ApplyResult.Failed("entity is in another region")

/**
 * One restore: every holder kind, and the worn stacks they share.
 */
internal class MaterialRun(
    private val restorer: MaterialRestorer,
    private val job: RollbackJobId,
    private val undo: Boolean,
    private val asOf: Long?,
    private val gone: Set<HolderId>,
    private val census: EntityCensus,
    private val locator: Census,
    private val exchange: Exchange,
    private val sink: SharedSink<Spill>,
) : HolderRun {
    private val server = restorer.server
    private val piles = Piles(restorer, exchange, sink)
    private val layouts = ConcurrentHashMap<HolderId, Map<Int, Pair<ItemKey, Long>>>()

    private class Hull(val holder: HolderId.Entity, val deltas: Map<ItemKey, Long>, val at: HolderId.Block)

    override suspend fun ground(holders: Map<HolderId.ItemEntity, Map<ItemKey, Long>>): List<Pair<HolderId, ApplyResult>> =
        piles.restore(holders, gone, census, locator)

    override suspend fun cargo(holders: Map<HolderId.Entity, Map<ItemKey, Long>>): List<Pair<HolderId, ApplyResult>> {
        readLayouts(holders.keys)
        val out = ArrayList<Pair<HolderId, ApplyResult>>(holders.size)
        val live = holders.filter { [holder, deltas] ->
            val late = holder in gone && deltas.values.all { it < 0L }
            if (late) out += holder to ENTITY_GONE_AT_PLAN
            !late
        }
        val found = locator.completed(census, live)
        for ([holder, deltas] in live) if (holder.uuid !in found.at) out += holder to spillForGone(holder, deltas)
        // A client catches the things of an entity only once it knows the entity
        if (live.keys.any { it.uuid in found.trackerNeeded }) delay(TRACKED_AFTER)
        val hulls = live.mapNotNull { [holder, deltas] -> found.at[holder.uuid]?.let { Hull(holder, deltas, it) } }
        return out + restorer.byRegion(hulls, { it.at.pos }) { world, hull -> hull.holder to judged { fill(world, hull) } }
    }

    private suspend fun fill(world: LiveWorld, hull: Hull): ApplyResult {
        val done = applyToEntity(hull.holder, hull.deltas)
        if (done === NO_HULL) spillGives(hull.holder, hull.deltas, world, hull.at.pos.above)
        if (done !== ELSEWHERE) return done
        return withContext(restorer.schedulers.entity(hull.holder.uuid)) { applyToEntity(hull.holder, hull.deltas) }
    }

    override fun placeOf(holder: HolderId): Any = holder.regionKey()

    override suspend fun inPlace(
        group: List<Map.Entry<HolderId, Map<ItemKey, Long>>>,
        one: suspend (HolderId, Map<ItemKey, Long>) -> Pair<HolderId, ApplyResult>,
    ): List<Pair<HolderId, ApplyResult>> {
        readLayouts(group.map { it.key }.filterIsInstance<HolderId.Block>())
        val each = suspend { group.map { [holder, deltas] -> one(holder, deltas) } }
        val at = group.first().key.blockPos() ?: return each()
        if (server.world(at.world) == null) return each()
        return restorer.byRegion(group, { it.key.blockPos() ?: at }, weight = NBT_WEIGHT) { _, [holder, deltas] -> one(holder, deltas) }
    }

    override suspend fun apply(holder: HolderId, deltas: Map<ItemKey, Long>): ApplyResult = when (holder) {
        is HolderId.Player -> restorer.deliveries.apply(holder, holder.uuid, stash = false, deltas, roundOf(deltas), exchange, sink)
        is HolderId.PlayerStash -> restorer.deliveries.apply(holder, holder.uuid, stash = true, deltas, roundOf(deltas), exchange, sink)
        is HolderId.Block -> withContext(restorer.schedulers.region(holder)) { applyToBlock(holder, deltas) }
        is HolderId.ItemEntity -> piles.take(holder, deltas)
        is HolderId.PlacedEntity -> takeProjectile(holder, deltas)
        is HolderId.Entity -> applyToEntity(holder, deltas)
        is HolderId.Custom -> applyToAddon(holder, deltas)
        is HolderId.PlacedBlock, is HolderId.Source, is HolderId.Sink, is HolderId.Escrow, is HolderId.Plugin -> ApplyResult.Ok
    }

    private fun roundOf(deltas: Map<ItemKey, Long>) = Round(job, undo, gives = deltas.values.any { it > 0L })

    private fun applyToBlock(holder: HolderId.Block, deltas: Map<ItemKey, Long>): ApplyResult {
        val world = server.world(holder.world) ?: return ApplyResult.Failed("world is not loaded")
        val block = world.blockAt(holder.pos)
        val slots = block.wholeSlots
        if (slots == null) {
            // The block rollback already finished
            val dropped = spillGives(holder, deltas, world, holder.pos.above)
            return ApplyResult.Failed(if (dropped) "$NOT_A_CONTAINER; what it was owed was dropped on the ground there" else NOT_A_CONTAINER)
        }
        val moves = Moves()
        exchange.move(slots, deltas, moves, layouts[holder].orEmpty())
        block.showSlots()
        restorer.spills.spill(holder, moves, world, holder.pos.above, sink)
        restorer.differ.rebaseline(holder, slots.all().values.totals())
        return moves.failure() ?: ApplyResult.Ok
    }

    private fun applyToEntity(holder: HolderId.Entity, deltas: Map<ItemKey, Long>): ApplyResult {
        val entity = server.entity(holder.uuid) ?: return NO_HULL
        if (!entity.isOurs) return ELSEWHERE
        val world = server.world(entity.place.world) ?: return NO_HULL
        val moves = Moves()
        leash(entity, deltas) { loose ->
            exchange.strap(entity, loose, moves) { rest ->
                val slots = entity.slots
                if (slots != null) exchange.move(slots, rest, moves, layouts[holder].orEmpty())
                else {
                    // An egg out of a chicken: nothing to put it into, so it lies under the animal
                    for ([key, delta] in rest) moves.short(key, -delta)
                    exchange.spill(rest, moves)
                }
            }
        }
        entity.showSlots()
        restorer.spills.spill(holder, moves, world, entity.place, sink)
        restorer.differ.rebaseline(holder, entity.carried().totals())
        return moves.failure() ?: ApplyResult.Ok
    }

    private suspend fun applyToAddon(holder: HolderId.Custom, deltas: Map<ItemKey, Long>): ApplyResult {
        val bound = Extensions.live.holder(holder)
            ?: return ApplyResult.Failed("${holder.kind} ${holder.id} is not known any more: its addon is gone.")
        val at = bound.place?.let(ApiConversions::pos)
        return withContext(at?.let { restorer.schedulers.region(HolderId.Block(it)) } ?: restorer.schedulers.global) {
            val slots = bound.slots(server) ?: return@withContext ApplyResult.Failed("${holder.kind} ${holder.id} is gone.")
            val moves = Moves()
            exchange.move(slots, deltas, moves)
            val world = at?.let { server.world(it.world) }
            if (world != null) restorer.spills.spill(holder, moves, world, at.center, sink)
            else if (moves.overflow.isNotEmpty()) {
                val lost = moves.overflow.joinToString { "${it.key.material} x${it.count}" }
                moves.problem("no room for $lost, and it has no place to drop them")
            }
            restorer.differ.rebaseline(holder, slots.all().values.totals())
            moves.failure() ?: ApplyResult.Ok
        }
    }

    private suspend fun takeProjectile(holder: HolderId.PlacedEntity, deltas: Map<ItemKey, Long>): ApplyResult {
        if (holder.uuid !in LiveProjectile || deltas.values.any { it > 0L }) return ApplyResult.Ok
        return withContext(restorer.schedulers.entity(holder.uuid)) {
            val projectile = server.entity(holder.uuid)
                ?: return@withContext ApplyResult.Failed("the projectile is no longer there")
            LiveProjectile.remove(holder.uuid)
            restorer.written.whileRestoring { projectile.remove() }
            ApplyResult.Ok
        }
    }

    // What a gone hull was owed goes on the ground where it last stood; giving it to nothing loses it
    private suspend fun spillForGone(holder: HolderId.Entity, deltas: Map<ItemKey, Long>): ApplyResult {
        if (deltas.values.any { it <= 0L }) return ENTITY_GONE_AFTER_RESTORE
        val here = restorer.whereabouts.lastKnown(holder.uuid) ?: return ENTITY_GONE_AFTER_RESTORE
        val world = server.world(here.world) ?: return ENTITY_GONE_AFTER_RESTORE
        withContext(restorer.schedulers.region(here)) { val _ = spillGives(holder, deltas, world, here.pos.above) }
        return ApplyResult.Failed("the entity is gone; what it was owed lies on the ground where it last stood")
    }

    private fun spillGives(holder: HolderId, deltas: Map<ItemKey, Long>, world: LiveWorld, at: Place): Boolean {
        val moves = Moves().also { exchange.spill(deltas, it) }
        val any = moves.overflow.isNotEmpty()
        restorer.spills.spill(holder, moves, world, at, sink)
        return any
    }

    // Read before the hop onto the thread that owns them
    private suspend fun readLayouts(holders: Collection<HolderId>) {
        val asOf = asOf ?: return
        coroutineScope {
            for (holder in holders) if (!layouts.containsKey(holder)) launch {
                layouts[holder] = (restorer.containerSlots.layoutAt(holder, asOf)
                    ?: restorer.containerSlots.layoutAt(holder, Long.MAX_VALUE)).orEmpty()
            }
        }
    }

    companion {
        private val TRACKED_AFTER = 100.milliseconds
    }
}

private val BlockPos.above: Place get() = Place(world, x + 0.5, y + 1.0, z + 0.5)

private fun BoundHolder.slots(server: LiveServer): Slots? {
    val held = read()?.map { it?.let(server::stack) }?.toMutableList() ?: return null
    return object : Slots {
        override val size = held.size
        override fun get(slot: Int) = held[slot]
        override fun set(slot: Int, stack: Stack?) {
            held[slot] = stack
            write(slot, stack?.game)
        }
    }
}
