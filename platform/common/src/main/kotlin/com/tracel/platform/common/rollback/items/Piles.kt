package com.tracel.platform.common.rollback.items

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.toBlockHolder
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.ApplyResult
import com.tracel.engine.model.rollback.ENTITY_GONE_AFTER_RESTORE
import com.tracel.engine.model.rollback.ENTITY_GONE_AT_PLAN
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.rollback.Spill
import com.tracel.platform.common.capture.items.Experience
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.structure.place
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.Place

private const val HIGHEST_LIFT = 2

/**
 * Things and experience on the ground.
 */
internal class Piles(
    private val restorer: MaterialRestorer,
    private val exchange: Exchange,
    private val sink: MutableCollection<Spill>,
) {
    private class Pile(val holder: HolderId.ItemEntity, val deltas: Map<ItemKey, Long>, val at: HolderId.Block)

    suspend fun restore(
        work: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
        gone: Set<HolderId>,
        census: EntityCensus,
        locator: Census,
    ): List<Pair<HolderId, ApplyResult>> {
        val out = ArrayList<Pair<HolderId, ApplyResult>>(work.size)
        val live = LinkedHashMap<HolderId.ItemEntity, Map<ItemKey, Long>>()
        val again = LinkedHashMap<HolderId.ItemEntity, Map<ItemKey, Long>>()
        for ([holder, deltas] in work) when (holder) {
            in gone if deltas.values.all { it < 0L } -> out += holder to ENTITY_GONE_AT_PLAN
            in gone if deltas.values.all { it > 0L } -> again[holder] = deltas
            else -> live[holder] = deltas
        }
        val found = locator.completed(census, live).at
        val lost = locator.confirmGone(live.keys.filterTo(HashSet()) { it.uuid !in found })
        val piles = ArrayList<Pile>(live.size)
        for ([holder, deltas] in live) {
            val at = found[holder.uuid] ?: if (holder in lost) null else restorer.groundWhereabouts.at(holder.uuid)
            when {
                at != null -> piles += Pile(holder, deltas, at)
                deltas.values.all { it > 0L } -> again[holder] = deltas
                else -> out += holder to ENTITY_GONE_AFTER_RESTORE
            }
        }
        // Only an undo knows where a drop came from; a rollback goes by its last whereabouts
        out += respawn(again, emptyMap())
        return out + restorer.byRegion(piles, { it.at.pos }) { _, pile -> pile.holder to judged { take(pile.holder, pile.deltas) } }
    }

    /**
     * Shrinks or removes a pile. It can only ever give one key, and never get any.
     */
    fun take(holder: HolderId.ItemEntity, deltas: Map<ItemKey, Long>): ApplyResult {
        val pile = restorer.server.entity(holder.uuid)
        val points = pile?.points
        val stack = pile?.pile
        val key = stack?.key ?: Experience.KEY.takeIf { points != null }
            ?: return ApplyResult.Failed("ground item no longer exists")
        val [wanted, delta] = deltas.entries.singleOrNull()
            ?: return ApplyResult.Failed("a ground item can only ever give one kind of item, got ${deltas.keys}")
        if (delta >= 0L) return ApplyResult.Failed("a ground item can only ever lose material during a rollback, got a gain")
        if (wanted.material != key.material) return ApplyResult.Failed("ground item is no longer ${wanted.material}")
        val left = (points ?: stack!!.count.toLong()) + delta
        if (stack != null) exchange.worn.took(stack.of(minOf(stack.count.toLong(), -delta).toInt()))
        if (left > 0L) {
            if (stack == null) pile.points = left else pile.pile = stack.of(left.toInt())
            return ApplyResult.Ok
        }
        // Undo must lay this pile here again, and the log never had a position
        restorer.groundWhereabouts.remember(pile.id, pile.place)
        restorer.spawns.forget(pile.id)
        restorer.written.whileRestoring { pile.remove() }
        // Short pile: pickup or merge. Silent success left the difference in two places
        return if (left == 0L) ApplyResult.Ok
        else ApplyResult.Failed("${wanted.material} x${-left} was no longer on the ground", mapOf(wanted to -left))
    }

    /**
     * Lays [work] down again, each where it was; if nobody knows, where its items come from.
     */
    suspend fun respawn(
        work: Map<HolderId.ItemEntity, Map<ItemKey, Long>>,
        respawnAt: Map<HolderId.ItemEntity, HolderId>,
    ): List<Pair<HolderId, ApplyResult>> {
        val out = ArrayList<Pair<HolderId, ApplyResult>>(work.size)
        val placed = ArrayList<Pile>(work.size)
        for ([holder, deltas] in work) {
            val where = restorer.groundWhereabouts.at(holder.uuid) ?: respawnAt[holder]?.toBlockHolder()
            when {
                where == null -> out += holder to ApplyResult.Failed("nowhere to put the drop back")
                restorer.server.world(where.world) == null -> out += holder to ApplyResult.Failed("world is not loaded")
                else -> placed += Pile(holder, deltas, where)
            }
        }
        return out + restorer.byRegion(placed, { it.at.pos }) { world, pile -> pile.holder to judged { lay(world, pile) } }
    }

    private fun lay(world: LiveWorld, pile: Pile): ApplyResult {
        val at = pile.at.pos
        val spot = restorer.groundWhereabouts.spotOf(pile.holder.uuid)?.let { Place(at.world, it.x, it.y, it.z) }
            ?.takeIf { it.block == at } ?: Place(at.world, at.x + 0.5, at.y.toDouble(), at.z + 0.5)
        val lift = (0..HIGHEST_LIFT).firstOrNull { world.blockAt(at.x, at.y + it, at.z).letsThrough } ?: 0
        val place = if (lift == 0) spot else spot.copy(y = at.y + lift.toDouble())
        val spills = restorer.spills
        val laid = ArrayList<Spill>()
        val moves = Moves()
        try {
            for ([key, count] in pile.deltas) when {
                count <= 0L -> Unit
                key == Experience.KEY -> laid += spills.dropExperience(pile.holder, count.toInt(), world, place)
                else -> exchange.stacks(key, count, moves).mapTo(laid) { spills.drop(pile.holder, it, world, place, still = true) }
            }
        } finally {
            spills.book(pile.holder, at, laid, sink)
        }
        return moves.failure() ?: ApplyResult.Ok
    }
}
