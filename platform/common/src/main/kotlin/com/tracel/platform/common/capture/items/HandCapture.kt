package com.tracel.platform.common.capture.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.craft.PlayerCraft
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.item.creativeGains
import com.tracel.engine.model.item.lostRelativeTo
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.common.capture.material.Stock
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.common.capture.material.drop.ContainerDrop
import com.tracel.platform.common.capture.material.drop.CraftDrop
import com.tracel.platform.common.capture.material.flow.CREATIVE_SOURCE
import com.tracel.platform.common.capture.material.flow.DESTROYED_SINK
import com.tracel.platform.common.capture.material.holder
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * What players do with items in their hands and in the containers they open.
 */
public class HandCapture(
    private val material: MaterialCapture,
    private val pending: PendingCaptures,
    private val differ: SnapshotDiffer,
) {
    private val filling = ConcurrentHashMap.newKeySet<Pair<UUID, HolderId>>()

    /**
     * [player] did something that may have changed what they hold, and what is in these [stocks],
     * with [cause] if it has a name of its own.
     */
    public fun changed(
        player: Pockets,
        stocks: Collection<Stock> = emptyList(),
        cause: CauseKind = CauseKind.PLAYER_ACTION,
    ) {
        for (stock in stocks) (stock.holder as? HolderId.Block)?.let { SignalCell.filled(it.pos, player.holder) }
        if (player.isLedgered || stocks.isNotEmpty()) material.reads.scheduleReconcile(player, stocks, cause)
    }

    /**
     * Somebody opened [stock], which is [at] this place.
     */
    public fun opened(stock: Stock, at: BlockPos?) {
        val holder = stock.holder
        if (holder !is HolderId.Block && holder !is HolderId.Entity) return
        material.opened(Deed(CauseKind.NATURAL, at = at), holder, stock.totals())
    }

    /**
     * [player] throws [item] straight out of the container [from].
     */
    public fun throwing(player: Pockets, from: HolderId, item: ItemKey) {
        if (from is HolderId.Block || from is HolderId.Entity) ContainerDrop.expect(player.uuid, from, item)
    }

    /**
     * The last of [item] broke in the hands of [player].
     */
    public fun wornOut(player: Pockets, item: ItemKey) {
        if (!player.isLedgered) return
        material.adjust(player.holder, item, -1L)
        material.move(
            deed = Deed(CauseKind.PLAYER_ACTION, player.holder, player.at),
            item = item,
            count = 1L,
            from = player.holder,
            to = DESTROYED_SINK,
        )
    }

    /**
     * [player] is about to take a [product] made from their [grid], [at] this place.
     *
     * [thrown] if it goes straight to the ground. [damage] is how worn the product already is.
     */
    public fun crafting(
        player: Pockets,
        grid: () -> Map<ItemKey, Long>,
        product: String?,
        at: BlockPos,
        thrown: Boolean,
        damage: Int?,
    ) {
        if (!player.isLedgered) return
        val before = grid()
        if (thrown) CraftDrop.expect(player.uuid)
        material.reads.craftOwed(player.uuid)
        player.later(gone = { material.reads.craftBooked(player.uuid) }) {
            try {
                val piles = CraftDrop.take(player.uuid)
                val consumed = before.lostRelativeTo(grid())
                if (consumed.isEmpty()) return@later
                val pockets = player.totals()
                material.craft(
                    deed = Deed(CauseKind.CRAFT, player.holder, at),
                    craft = PlayerCraft(
                        player = player.holder,
                        ingredients = consumed.map { [key, count] -> Ingredient(player.holder, key, Quantity(count)) },
                        recipeMakes = product,
                        pockets = pockets,
                        // Diffed here, in click order: on the storage thread a second craft had already moved the snapshot on
                        changes = differ.diffIfSeeded(player.holder, pockets),
                        thrown = piles,
                        damage = damage,
                    ),
                )
            } finally {
                material.reads.craftBooked(player.uuid)
            }
        }
    }

    /**
     * [player] clicks the block [stock] [at] this place, which had [before] in it: a shelf, a pot, a lectern.
     */
    public fun filling(player: Pockets, stock: Stock, at: BlockPos, before: Map<ItemKey, Long>?) {
        val holder = stock.holder
        if (!filling.add(player.uuid to holder)) return
        material.reads.readOwed(player.uuid)
        pending.later(at, FILL_TICKS) {
            filling.remove(player.uuid to holder)
            val after = stock.totals()
            stock.slots()?.let { material.layouts.capture(holder, it) }
            val gained = if (player.isCreative && before != null) creativeGains(before, after) else emptyMap()
            if (gained.isEmpty()) return@later material.reads.reconcile(player, listOf(stock))
            material.book(
                deed = Deed(CauseKind.PLAYER_ACTION, player.holder, at),
                flows = gained.map { [item, count] -> Flow(item, Quantity(count), CREATIVE_SOURCE, holder, FlowKind.MINT) },
            )
            differ.rebaseline(holder, after)
            material.reads.reconcile(player)
        }
    }

    /**
     * [stock] [at] this place throws out [disc] because [player] clicked it.
     */
    public fun ejected(player: Pockets, stock: Stock, at: BlockPos, disc: Map<ItemKey, Long>) {
        val holder = stock.holder
        material.releasing(Deed(CauseKind.PLAYER_ACTION, player.holder, at), listOf(BlockRelease(holder, at, disc)))
        pending.later(at) { differ.rebaseline(holder, emptyMap()) }
    }

    /**
     * [player] is dead, by [killer], and all they had [dropped] is about to lie there.
     */
    public fun died(player: Pockets, killer: UUID?, dropped: Map<ItemKey, Long>) {
        material.reads.died(player.uuid)
        if (!player.isLedgered || dropped.isEmpty()) return
        material.releasing(
            deed = Deed(CauseKind.PLAYER_ACTION, killer?.let(HolderId::Player) ?: player.holder, player.at),
            releases = listOf(BlockRelease(player.holder, player.at, dropped)),
        )
    }

    companion {
        private const val FILL_TICKS = 2L
    }
}
