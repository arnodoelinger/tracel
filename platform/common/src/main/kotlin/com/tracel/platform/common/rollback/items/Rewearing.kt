package com.tracel.platform.common.rollback.items

import com.tracel.engine.log.WearLog
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.WearMark
import com.tracel.engine.model.lot.damageAt
import com.tracel.engine.model.lot.damageNow
import com.tracel.engine.model.rollback.WearEnd
import com.tracel.platform.common.capture.material.holder
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.server.game
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Gives tools the damage they had.
 */
internal class Rewearing(private val restorer: MaterialRestorer, private val wear: WearLog) {
    private class Rewear(val lot: LotId, val key: ItemKey, val holder: HolderId, val current: Int?, val target: Int)

    suspend fun rewear(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long) {
        if (ends.isEmpty()) return
        val [rewears, produced] = restorer.unit.atomically { plan(ends, leaving, asOf) }
        val changing = rewears.groupBy { it.holder }.filterValues { group -> group.any { it.current != it.target } }
        if (changing.isEmpty()) return
        val done = coroutineScope {
            changing.map { [holder, wanted] -> async { at(holder) { rewear(it, wanted, produced) }.orEmpty() } }.awaitAll().flatten()
        }
        if (done.isEmpty()) return
        val now = System.currentTimeMillis()
        restorer.unit.atomically {
            for ([rewear, before] in done) wear.record(WearMark(rewear.lot, now, before, rewear.target))
        }
    }

    private suspend fun plan(ends: List<WearEnd>, leaving: List<LotId>, asOf: Long): Pair<List<Rewear>, Map<ItemKey, Set<Int>>> {
        val keys = (ends.map { it.history } + leaving).associateWith { restorer.ledger.lot(it).itemKey }.filterValues(game::wears)
        val marks = wear.marksOf(keys.keys)
        val produced = HashMap<ItemKey, MutableSet<Int>>()
        for ([lot, key] in keys) {
            val damages = produced.getOrPut(key) { hashSetOf(0) }
            marks[lot]?.damageNow?.let(damages::add)
        }
        val rewears = ends.mapNotNull { end ->
            val history = marks[end.history] ?: return@mapNotNull null
            Rewear(
                lot = end.lot,
                key = keys[end.history] ?: return@mapNotNull null,
                holder = end.holder,
                current = if (end.fresh) null else history.damageNow,
                target = history.damageAt(asOf) ?: return@mapNotNull null,
            )
        }
        return rewears to produced
    }

    private suspend fun <T> at(holder: HolderId, work: (Slots) -> T): T? {
        val server = restorer.server
        return when (holder) {
            is HolderId.Player -> withContext(restorer.schedulers.entity(holder.uuid)) { server.player(holder.uuid)?.slots?.let(work) }
            is HolderId.PlayerStash -> withContext(restorer.schedulers.entity(holder.uuid)) { server.player(holder.uuid)?.stash?.let(work) }
            is HolderId.Entity -> withContext(restorer.schedulers.entity(holder.uuid)) { server.entity(holder.uuid)?.slots?.let(work) }
            is HolderId.Block -> withContext(restorer.schedulers.region(holder)) {
                server.world(holder.world)?.blockAt(holder.pos)?.wholeSlots?.let(work)
            }
            else -> null
        }
    }

    private fun rewear(slots: Slots, wanted: List<Rewear>, produced: Map<ItemKey, Set<Int>>): List<Pair<Rewear, Int>> {
        val free = slots.all().toMutableMap()
        val done = ArrayList<Pair<Rewear, Int>>(wanted.size)

        fun claim(rewear: Rewear, fits: (Int) -> Boolean): Boolean {
            val [slot, stack] = free.entries.firstOrNull { [_, it] -> it.key == rewear.key && it.damage?.let(fits) == true } ?: return false
            val before = checkNotNull(stack.damage)
            free.remove(slot)
            if (before == rewear.target) return true
            slots[slot] = stack.worn(rewear.target)
            done += rewear to before
            return true
        }

        val loose = wanted.filter { it.current == null || !claim(it) { damage -> damage == it.current } }
        val owed = loose.groupingBy { it.key }.eachCount()
        for (rewear in loose) {
            val ours = produced[rewear.key].orEmpty()
            // More of them than we owe: no way to tell which one is meant
            if (free.values.count { it.key == rewear.key && it.damage in ours } > owed.getValue(rewear.key)) continue
            val _ = claim(rewear) { it in ours }
        }
        return done
    }
}
