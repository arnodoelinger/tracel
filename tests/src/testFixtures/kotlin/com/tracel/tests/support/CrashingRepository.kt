package com.tracel.tests.support

import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.AccountLot
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.transaction.TxnId

class CrashingRepository(
    private val inner: LotRepository,
    private val crashAt: Int,
) : LotRepository by inner {
    private var writes = 0

    private fun count() {
        if (writes++ == crashAt) throw SimulatedCrash(crashAt)
    }

    override suspend fun createLot(itemKey: ItemKey, quantity: Quantity, createdBy: TxnId): Lot {
        count()
        return inner.createLot(itemKey, quantity, createdBy)
    }

    override suspend fun place(holder: HolderId, lotId: LotId, quantity: Quantity): AccountLot {
        count()
        return inner.place(holder, lotId, quantity)
    }

    override suspend fun placeAll(holder: HolderId, portions: List<LotPortion>) {
        count()
        inner.placeAll(holder, portions)
    }

    override suspend fun remove(holder: HolderId, lotId: LotId) {
        count()
        inner.remove(holder, lotId)
    }

    override suspend fun rehome(from: HolderId, to: HolderId, lotId: LotId): Quantity {
        count()
        return inner.rehome(from, to, lotId)
    }

    override suspend fun rehomeAll(from: HolderId, to: HolderId, lotIds: List<LotId>): Map<LotId, Quantity> {
        count()
        return inner.rehomeAll(from, to, lotIds)
    }

    override suspend fun recordEdge(edge: LotEdge) {
        count()
        inner.recordEdge(edge)
    }

    override suspend fun removeEdge(parent: LotId, child: LotId) {
        count()
        inner.removeEdge(parent, child)
    }
}

class SimulatedCrash(write: Int) : Exception("simulated crash before write $write")
