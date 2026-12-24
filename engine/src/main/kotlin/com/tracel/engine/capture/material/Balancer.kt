package com.tracel.engine.capture.material

import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.HolderOrder
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity

/**
 * Turns raw "this holder gained / lost N units" observations into a balanced list of [Flow]s,
 * without needing to know why the change happened.
 *
 * Equal amounts pair first, the rest pair in [HolderOrder]. Whatever has no counterpart
 * is minted or burned.
 */
public fun List<HolderDelta>.toFlows(): List<Flow> =
    filter { it.delta != 0L }
        .groupBy { it.itemKey }
        .flatMap { [item, deltas] -> flowsOfOneItem(item, deltas) }

/**
 * What is left of [holder]'s changes once the [known] flows are taken out, so nothing is booked twice.
 */
internal fun List<HolderDelta>.unexplainedBy(known: List<Flow>, holder: HolderId): List<HolderDelta> {
    val left = LinkedHashMap<ItemKey, Long>()
    for ((val itemKey, val delta) in this) left.merge(itemKey, delta, Long::plus)
    for ((val itemKey, val quantity, val source, val destination) in known) {
        if (source == holder) left.merge(itemKey, quantity.raw, Long::plus)
        if (destination == holder) left.merge(itemKey, -quantity.raw, Long::plus)
    }
    return left.map { [item, delta] -> HolderDelta(holder, item, delta) }
}

private fun flowsOfOneItem(item: ItemKey, deltas: List<HolderDelta>): List<Flow> {
    val sorted = deltas.sortedWith(compareBy(HolderOrder) { it.holder })
    val givers = sorted.filter { it.delta < 0 }.mapTo(ArrayDeque()) { it.copy(delta = -it.delta) }
    val takers = ArrayDeque<HolderDelta>()
    val flows = ArrayList<Flow>()

    // Equal amounts are most likely one move
    for (taker in sorted.filter { it.delta > 0 }) {
        val giver = givers.firstOrNull { it.delta == taker.delta }
        if (giver == null) {
            takers += taker
        } else {
            givers -= giver
            flows += move(item, taker.delta, giver, taker)
        }
    }

    // The rest go in order, and whoever is not done yet stays first in line
    while (givers.isNotEmpty() && takers.isNotEmpty()) {
        val giver = givers.removeFirst()
        val taker = takers.removeFirst()
        val count = minOf(giver.delta, taker.delta)
        flows += move(item, count, giver, taker)
        if (giver.delta > count) givers.addFirst(giver.copy(delta = giver.delta - count))
        if (taker.delta > count) takers.addFirst(taker.copy(delta = taker.delta - count))
    }

    givers.mapTo(flows) { burn(item, it) }
    takers.mapTo(flows) { mint(item, it) }
    return flows
}

private fun move(item: ItemKey, count: Long, giver: HolderDelta, taker: HolderDelta): Flow =
    Flow(item, Quantity(count), giver.holder, taker.holder, FlowKind.MOVE)

private fun burn(item: ItemKey, giver: HolderDelta): Flow {
    val kind = if (giver.fromGap) SinkKind.UNTRACKED_GAP else SinkKind.UNATTRIBUTED
    return Flow(item, Quantity(giver.delta), giver.holder, HolderId.Sink(kind), FlowKind.BURN)
}

private fun mint(item: ItemKey, taker: HolderDelta): Flow {
    val kind = if (taker.fromGap) SourceKind.UNTRACKED_GAP else SourceKind.UNATTRIBUTED
    return Flow(item, Quantity(taker.delta), HolderId.Source(kind), taker.holder, FlowKind.MINT)
}
