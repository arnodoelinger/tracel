package com.tracel.platform.common.capture.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.item.lostRelativeTo
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.material.Goods
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.common.capture.material.flow.DESTROYED_SINK
import com.tracel.platform.common.tick.tickMap
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * Items that move and change without a player: dispensers, crafters, furnaces, hoppers, golems.
 */
public class MachineCapture(
    private val material: MaterialCapture,
    private val pending: PendingCaptures,
    private val triggers: RedstoneTrigger,
) {
    private val cooking = ConcurrentHashMap.newKeySet<HolderId>()
    private val seeding = ConcurrentHashMap.newKeySet<HolderId>()
    private val visits = tickMap<HolderId, Visit>(VISIT_TICKS)

    private class Visit(val golem: UUID, val chest: Map<ItemKey, Long>, val hand: Map<ItemKey, Long>)

    /**
     * The dispenser or [dropper] [at] this place lets go of [goods], or puts them on [wearer].
     */
    public fun dispensed(
        at: BlockPos,
        goods: Goods,
        dropper: Boolean,
        wearer: HolderId? = null,
    ) {
        val dispenser = HolderId.Block(at)
        val by = triggers.recentPressNear(at)
        val cause = when {
            by is HolderId.Player -> CauseKind.PLAYER_ACTION
            dropper -> CauseKind.DROPPER
            else -> CauseKind.DISPENSER
        }
        val deed = Deed(cause, by, at)
        if (wearer == null) {
            return material.releasing(deed, listOf(BlockRelease(dispenser, at, mapOf(goods.key to goods.count))))
        }
        material.adjust(dispenser, goods.key, -goods.count)
        material.adjust(wearer, goods.key, goods.count)
        material.changeNow(
            deed = deed,
            deltas = listOf(
                HolderDelta(dispenser, goods.key, -goods.count),
                HolderDelta(wearer, goods.key, goods.count),
            ),
            giver = dispenser,
        )
    }

    /**
     * The crafter [stock] [at] this place is about to make [product], for the container [into] or for the ground.
     */
    public fun crafted(at: BlockPos, stock: Stock, product: Goods, into: HolderId?) {
        val holder = stock.holder
        val before = stock.totals()
        val deed = Deed(CauseKind.CRAFT, at = at)
        if (into == null) material.releasing(deed, listOf(BlockRelease(holder, at, mapOf(product.key to product.count))))
        pending.later(at) {
            val consumed = before.lostRelativeTo(stock.totals())
            if (consumed.isNotEmpty()) material.craft(
                deed = deed,
                ingredients = consumed.map { [key, count] -> Ingredient(holder, key, Quantity(count)) },
                product = Product(holder, product.key, Quantity(product.count)),
                into = into,
            )
        }
    }

    /**
     * The furnace, campfire or brewing stand [at] this place used something up or made something.
     * [stock] is what stands there a tick later.
     */
    public fun cooked(at: BlockPos, cause: CauseKind, stock: () -> Stock?) {
        val holder = HolderId.Block(at)
        material.reads.settle(holder)
        if (!cooking.add(holder)) return
        pending.later(at) {
            cooking.remove(holder)
            if (material.reads.reconcilePending(holder)) return@later
            stock()?.let { material.reads.reconcile(Deed(cause, at = at), holder, it.totals()) }
        }
    }

    /**
     * A hopper takes [goods] out of one stock and puts them into another, or tries to. What came of
     * it is read a tick later.
     */
    public fun moved(at: BlockPos, from: Stock, into: Stock, goods: Goods) {
        val fromNew = !material.seeded(from.holder) && seeding.add(from.holder)
        val intoNew = !material.seeded(into.holder) && seeding.add(into.holder)
        if (fromNew || intoNew) pending.later(at) {
            if (fromNew) seed(at, from, goods, +1)
            if (intoNew) seed(at, into, goods, -1)
            seeding -= from.holder
            seeding -= into.holder
        }
        material.automation.settleLater(at, CauseKind.HOPPER, from, into)
    }

    /**
     * The composter [at] this place ate [goods] a hopper gave it.
     */
    public fun composted(at: BlockPos, goods: Goods): Unit = material.move(
        deed = Deed(CauseKind.NATURAL),
        item = goods.key,
        count = goods.count,
        from = HolderId.Block(at),
        to = DESTROYED_SINK,
    )

    /**
     * [golem], with this in its [hand], opens [chest].
     */
    public fun golemOpened(
        golem: UUID,
        at: BlockPos,
        chest: Stock,
        hand: Map<ItemKey, Long>,
    ) {
        val inside = chest.totals()
        material.opened(Deed(CauseKind.NATURAL, at = at), chest.holder, inside, baseline = true)
        visits.put(chest.holder, Visit(golem, inside, hand))
    }

    /**
     * Whoever opened [chest] closes it. [handOf] a golem is what it holds now, if it still lives.
     */
    public fun golemClosed(at: BlockPos, chest: Stock, handOf: (UUID) -> Map<ItemKey, Long>?) {
        val holder = chest.holder
        val visit = visits.remove(holder) ?: return
        val hand = handOf(visit.golem) ?: return
        val inside = chest.totals()
        val by = HolderId.Entity(visit.golem)
        val deed = Deed(CauseKind.ENTITY_ACTION, by, at)
        for (key in visit.chest.keys + inside.keys) {
            val put = (inside[key] ?: 0L) - (visit.chest[key] ?: 0L)
            val held = (hand[key] ?: 0L) - (visit.hand[key] ?: 0L)
            if (put < 0L && held > 0L) {
                val taken = minOf(-put, held)
                material.adjust(holder, key, -taken)
                material.move(deed, key, taken, holder, by)
            } else if (put > 0L && held < 0L) {
                val given = minOf(put, -held)
                material.adjust(holder, key, given)
                material.move(deed, key, given, by, holder)
            }
        }
    }

    private fun seed(at: BlockPos, stock: Stock, moved: Goods, sign: Int) {
        val totals = HashMap(stock.totals())
        val before = (totals[moved.key] ?: 0L) + sign * moved.count
        if (before > 0L) totals[moved.key] = before else totals.remove(moved.key)
        material.opened(Deed(CauseKind.NATURAL, at = at), stock.holder, totals, baseline = true)
    }

    companion {
        private const val VISIT_TICKS = 400L
    }
}
