package com.tracel.engine.ledger

import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.holder.isPseudo
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity
import com.tracel.model.lot.Lot
import com.tracel.model.lot.LotEdge
import com.tracel.model.lot.LotId
import com.tracel.model.lot.LotPortion
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.transaction.TxnId

/**
 * Sends [quantity] of [itemKey] that came from [lotId] back to [to], the way
 * a rollback gives material back.
 *
 * What happens depends on what [from] still holds of that lot:
 *
 * - Exactly [quantity]: the placement moves whole
 * - More: [quantity] is split off the lot and moved
 * - Less, or nothing because it was split or moved on: the pieces the lot split into are followed,
 *   and only what they cannot cover is taken by FIFO
 */
internal suspend fun LotLedger.moveBack(
    from: HolderId,
    to: HolderId,
    lotId: LotId,
    itemKey: ItemKey,
    quantity: Quantity,
    txn: TxnId,
): Unit = atomically {
    val traced = repo.placementOf(from, lotId)?.remaining?.raw ?: 0L
    when {
        traced > quantity.raw -> deposit(to, listOf(takeExactly(from, lotId, quantity, txn)))
        traced == quantity.raw -> repo.rehome(from, to, lotId)

        // Moved or split since: follow its pieces, as a withdrawal does, before any FIFO fallback
        else -> deposit(to, withdrawBack(from, lotId, itemKey, quantity, txn))
    }
}

/**
 * Burns [quantity] of [itemKey] that came from [lotId] where it sits at [from], following
 * split pieces and falling back to FIFO for what they cannot cover.
 *
 * The burn-side twin of [moveBack].
 */
internal suspend fun LotLedger.burnBack(
    from: HolderId,
    lotId: LotId,
    itemKey: ItemKey,
    quantity: Quantity,
    reason: SinkKind,
    txn: TxnId,
): Unit = atomically {
    deposit(HolderId.Sink(reason), withdrawBack(from, lotId, itemKey, quantity, txn))
}

/**
 * Does a craft again that a rollback unmade: the exact inverse of the [withdrawExact]
 * and [restore] pair an unmake does.
 *
 * [inputs] are consumed at [holder], following split pieces. Pieces other than the original
 * lot, such as a split part or a stand-in taken by FIFO, are linked to what the craft made
 * by a [LotEdge.Transform]; without that edge a later rollback of the piece's own history found
 * nothing to put back. Then every output is [restore]d where it was.
 */
internal suspend fun LotLedger.recraft(
    holder: HolderId,
    outputs: List<Pair<HolderId, LotPortion>>,
    inputs: List<Pair<LotId, Quantity>>,
    txn: TxnId,
): Unit = atomically {
    val taken = inputs.flatMap { [lotId, quantity] -> withdrawBack(holder, lotId, repo.lot(lotId).itemKey, quantity, txn) }
    val output = outputs.firstOrNull()?.second?.lotId?.let { madeAs(it) }
    if (output != null) {
        val before = inputs.mapTo(HashSet()) { it.first }
        val now = taken.mapTo(HashSet()) { it.lotId }

        for (lotId in before - now) repo.removeEdge(lotId, output)

        // A split piece or a FIFO stand-in went into the remade output too: without the edge it just
        // vanished, and a later rollback of its own history found it gone and put nothing back.
        for ([piece, amount] in taken) {
            if (piece !in before) repo.recordEdge(LotEdge.Transform(output, piece, amount, txn, holder))
        }
    }
    for ([at, portion] in outputs) restore(at, portion.lotId, portion.quantity)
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
    job: RollbackJobId
): Lot =
    atomically {
        val itemKey = repo.lot(originalLotId).itemKey
        val lot = repo.createLot(itemKey, quantity, txn)
        repo.place(holder, lot.id, quantity)
        repo.recordEdge(LotEdge.Compensate(lot.id, originalLotId, quantity, job))
        lot
    }

/**
 * The lot [job] created in place of [originalLotId], or `null` if it created none.
 */
internal suspend fun LotLedger.compensationOf(originalLotId: LotId, job: RollbackJobId): LotId? =
    repo.findCompensateEdge(originalLotId, job)?.child

/**
 * Forgets the [LotEdge.Compensate] that [job] recorded for [originalLotId], if there is one.
 * The stand-in lot stays.
 */
internal suspend fun LotLedger.uncompensate(originalLotId: LotId, job: RollbackJobId): Unit = atomically {
    (val child, val parent) = repo.findCompensateEdge(originalLotId, job) ?: return@atomically
    repo.removeEdge(parent, child)
}

private suspend fun LotLedger.madeAs(piece: LotId): LotId {
    var lot = piece
    while (true) {
        val into = repo.edgesInto(lot)
        if (into.any { it is LotEdge.Transform }) return lot
        lot = into.firstNotNullOfOrNull { (it as? LotEdge.Split)?.parent } ?: return piece
    }
}

private suspend fun LotLedger.withdrawBack(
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
        val placed = repo.placementOf(from, id)?.remaining
        if (placed == null) {
            for (edge in repo.edgesFrom(id)) if (edge is LotEdge.Split) frontier += edge.child
        } else if (placed.raw <= owed) {
            taken += withdrawExact(from, id)
            owed -= placed.raw
        } else {
            taken += takeExactly(from, id, Quantity(owed), txn)
            owed = 0L
        }
    }
    if (owed > 0L && !from.isPseudo()) taken += withdraw(from, itemKey, Quantity(owed), txn)
    return taken
}

private suspend fun LotLedger.takeExactly(holder: HolderId, lotId: LotId, quantity: Quantity, txn: TxnId): LotPortion {
    (val lot, val remaining) = repo.placementOf(holder, lotId) ?: error("Lot $lotId is not currently placed at $holder.")
    val left = (remaining - quantity) ?: return withdrawExact(holder, lotId)
    val taken = repo.createLot(lot.itemKey, quantity, txn)
    val kept = repo.createLot(lot.itemKey, left, txn)
    repo.recordEdge(LotEdge.Split(taken.id, lotId, quantity))
    repo.recordEdge(LotEdge.Split(kept.id, lotId, left))
    repo.replace(holder, lotId, kept.id, left)
    return LotPortion(taken.id, quantity)
}
