package com.tracel.engine.ledger

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.isPseudo
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.AccountLot
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.transaction.TxnId

/**
 * Sends [quantity] of [itemKey] that came from [lotId] back to [to], the way
 * a rollback gives material back.
 *
 * A lot that is still whole keeps its place in the queue. One that was split or moved on
 * is followed, see [takeBack].
 */
internal suspend fun LotLedger.moveBack(
    from: HolderId,
    to: HolderId,
    lotId: LotId,
    itemKey: ItemKey,
    quantity: Quantity,
    txn: TxnId,
): Unit = atomically {
    if (placementOf(from, lotId)?.remaining == quantity) {
        val _ = rehome(from, to, lotId)
    } else {
        placeAll(to, takeBack(from, lotId, itemKey, quantity, txn))
    }
}

/**
 * Burns [quantity] of [itemKey] that came from [lotId]. The burn-side twin of [moveBack].
 */
internal suspend fun LotLedger.burnBack(
    from: HolderId,
    lotId: LotId,
    itemKey: ItemKey,
    quantity: Quantity,
    reason: SinkKind,
    txn: TxnId,
): Unit = atomically {
    placeAll(HolderId.Sink(reason), takeBack(from, lotId, itemKey, quantity, txn))
}

/**
 * Does a craft again that a rollback unmade: [inputs] are consumed at [holder] and every one of
 * [outputs] is put back where it was.
 *
 * What was consumed can differ from last time: a split part, a stand-in taken by FIFO.
 * The edges to the product follow it; without them a later rollback of the piece's own history
 * found it gone and put nothing back.
 */
internal suspend fun LotLedger.recraft(
    holder: HolderId,
    outputs: List<Pair<HolderId, LotPortion>>,
    inputs: List<Pair<LotId, Quantity>>,
    txn: TxnId,
): Unit = atomically {
    val taken = inputs.flatMap { [lotId, quantity] -> takeBack(holder, lotId, lot(lotId).itemKey, quantity, txn) }
    val made = outputs.firstOrNull()?.let { [_, portion] -> madeAs(portion.lotId) }
    if (made != null) {
        val before = inputs.mapTo(HashSet()) { it.first }
        val now = taken.mapTo(HashSet()) { it.lotId }
        for (lotId in before - now) removeEdge(lotId, made)
        for ((lotId, quantity) in taken) {
            if (lotId !in before) recordEdge(LotEdge.Transform(made, lotId, quantity, txn, holder))
        }
    }
    for ([at, portion] in outputs) {
        val _ = place(at, portion.lotId, portion.quantity)
    }
}

/**
 * Creates a stand-in of [quantity] at [holder] for [originalLotId], which is gone,
 * and links the two with a [LotEdge.Compensate] for [job].
 */
internal suspend fun LotLedger.compensate(
    holder: HolderId,
    originalLotId: LotId,
    quantity: Quantity,
    txn: TxnId,
    job: RollbackJobId,
): Unit = atomically {
    val standIn = mint(holder, lot(originalLotId).itemKey, quantity, txn)
    recordEdge(LotEdge.Compensate(standIn.id, originalLotId, quantity, job))
}

private suspend fun LotLedger.madeAs(piece: LotId): LotId {
    var lot = piece
    while (true) {
        val into = edgesInto(lot)
        if (into.any { it is LotEdge.Transform }) return lot
        lot = into.firstNotNullOfOrNull { (it as? LotEdge.Split)?.parent } ?: return piece
    }
}

private suspend fun LotLedger.takeBack(
    from: HolderId,
    lotId: LotId,
    itemKey: ItemKey,
    quantity: Quantity,
    txn: TxnId,
): List<LotPortion> {
    var owed = quantity.raw
    val taken = ArrayList<LotPortion>()
    val frontier = ArrayDeque(listOf(lotId))
    val seen = HashSet<LotId>()
    while (owed > 0L && frontier.isNotEmpty()) {
        val id = frontier.removeFirst()
        if (!seen.add(id)) continue
        val placed = placementOf(from, id)
        if (placed == null) {
            for (edge in edgesFrom(id)) if (edge is LotEdge.Split) frontier += edge.child
            continue
        }
        val portion = if (placed.remaining.raw <= owed) takeLot(from, id) else takePart(placed, Quantity(owed), txn)
        taken += portion
        owed -= portion.quantity.raw
    }
    if (owed > 0L && !from.isPseudo()) taken += takeFifo(from, itemKey, Quantity(owed), txn)
    return taken
}

private suspend fun LotLedger.takePart(placed: AccountLot, quantity: Quantity, txn: TxnId): LotPortion {
    (val id, val itemKey) = placed.lot
    val left = checkNotNull(placed.remaining - quantity) { "Taking all of lot $id is not a split." }
    val taken = createLot(itemKey, quantity, txn)
    val kept = createLot(itemKey, left, txn)
    recordEdge(LotEdge.Split(taken.id, id, quantity))
    recordEdge(LotEdge.Split(kept.id, id, left))
    replace(placed.holder, id, kept.id, left)
    return LotPortion(taken.id, quantity)
}
