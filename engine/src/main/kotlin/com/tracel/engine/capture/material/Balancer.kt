package com.tracel.engine.capture.material

import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.flow.HolderDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.HolderOrder
import com.tracel.model.holder.SinkKind
import com.tracel.model.holder.SourceKind
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity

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

private fun flowsOfOneItem(item: ItemKey, deltas: List<HolderDelta>): List<Flow> {
    // Below, delta is the unpaired remainder, positive on both sides
    val [got, lost] = deltas.sortedWith(compareBy(HolderOrder) { it.holder }).partition { it.delta > 0 }
    val receivers = got.toMutableList()
    val givers = lost.mapTo(ArrayList()) { it.copy(delta = -it.delta) }
    val flows = ArrayList<Flow>()

    fun MutableList<HolderDelta>.explain(one: HolderDelta, count: Long) {
        val at = indexOf(one)
        if (one.delta == count) removeAt(at) else this[at] = one.copy(delta = one.delta - count)
    }

    // No giver means a mint, no receiver means a burn
    fun settle(giver: HolderDelta?, receiver: HolderDelta?) {
        val count = minOf(giver?.delta ?: Long.MAX_VALUE, receiver?.delta ?: Long.MAX_VALUE)
        val gap = (giver ?: receiver)?.fromGap == true
        flows += Flow(
            itemKey = item,
            quantity = Quantity(count),
            source = giver?.holder ?: HolderId.Source(if (gap) SourceKind.UNTRACKED_GAP else SourceKind.UNATTRIBUTED),
            destination = receiver?.holder ?: HolderId.Sink(if (gap) SinkKind.UNTRACKED_GAP else SinkKind.UNATTRIBUTED),
            kind = if (giver == null) FlowKind.MINT else if (receiver == null) FlowKind.BURN else FlowKind.MOVE,
        )
        giver?.let { givers.explain(it, count) }
        receiver?.let { receivers.explain(it, count) }
    }

    // Equal amounts are most likely one move
    for (receiver in got) settle(givers.firstOrNull { it.delta == receiver.delta } ?: continue, receiver)
    while (givers.isNotEmpty() || receivers.isNotEmpty()) settle(givers.firstOrNull(), receivers.firstOrNull())
    return flows
}
