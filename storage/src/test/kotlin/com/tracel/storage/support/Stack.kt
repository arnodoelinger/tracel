package com.tracel.storage.support

import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.engine.rollback.ledger.apply.RollbackWriter
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.StoredCounters
import com.tracel.storage.capture.CaptureDrainer
import com.tracel.storage.capture.CaptureGate
import com.tracel.storage.capture.CaptureRing
import com.tracel.storage.capture.drainOnce
import com.tracel.storage.codec.History
import com.tracel.storage.history.StoredContainerSlotLog
import com.tracel.storage.history.StoredTransactionLog
import com.tracel.storage.history.StoredWorldLog
import com.tracel.storage.ledger.StoredLotRepository
import com.tracel.storage.ledger.StoredPendingDeliveries
import com.tracel.storage.lsm.LsmEngine
import com.tracel.storage.lsm.LsmOptions
import com.tracel.storage.rollback.StoredLeases
import com.tracel.storage.rollback.StoredLedgerJournal
import com.tracel.storage.rollback.StoredRollbackJobs
import java.nio.file.Path

class Stack(
    path: Path,
    config: LsmOptions = LsmOptions(),
    ringSlots: Int = TracelStorage.DEFAULT_RING_SLOTS,
    overflowSlots: Int = ringSlots * CaptureRing.OVERFLOW_FACTOR,
) : AutoCloseable {
    val storage: TracelStorage =
        TracelStorage.open(path, ringSlots = ringSlots, overflowSlots = overflowSlots) {
            LsmEngine(
                it,
                History.configured(config)
            )
        }
    val counters: StoredCounters = StoredCounters(storage)
    val repo: StoredLotRepository = StoredLotRepository(storage, counters)
    val ledger: LotLedger = LotLedger(repo)
    val log: StoredTransactionLog = StoredTransactionLog(storage)
    val worldLog: StoredWorldLog = StoredWorldLog(storage)
    val containerSlots: StoredContainerSlotLog = StoredContainerSlotLog(storage, counters)
    val worldCapture: WorldRecorder =
        WorldRecorder(worldLog, counters::nextSeqRange)
    val leases: StoredLeases = StoredLeases(storage)
    val jobs: StoredRollbackJobs = StoredRollbackJobs(storage)
    val journal: StoredLedgerJournal = StoredLedgerJournal.forRollback(storage)
    val undoJournal: StoredLedgerJournal = StoredLedgerJournal.forUndo(storage)
    val pending: StoredPendingDeliveries = StoredPendingDeliveries(storage, counters)
    val capture: Recorder = Recorder(ledger, log, counters::nextTxnId) { counters.nextSeq() }
    val gate: CaptureGate = CaptureGate(storage.ring)

    val drainer: CaptureDrainer = CaptureDrainer(
        storage = storage,
        ring = storage.ring,
        interning = storage.interning,
        sink = { deed, deltas -> capture.record(deed, deltas) },
        releaseSink = { deed, from, to -> capture.empty(deed, from, to) },
        worldSink = { edits -> worldCapture.record(edits) },
    )

    fun rollbackLedger(ledger: LotLedger = this.ledger): RollbackLedger = RollbackLedger(
        ledger = ledger,
        leases = leases,
        writer = RollbackWriter(
            ledger = ledger,
            log = log,
            journal = journal,
            nextTxnId = counters::nextTxnId,
            nextSeq = counters::nextSeq,
        ),
    )

    suspend fun mint(at: HolderId, item: ItemKey, amount: Long): Lot =
        ledger.mint(at, item, Quantity(amount), counters.nextTxnId())

    suspend fun move(from: HolderId, to: HolderId, item: ItemKey, amount: Long) {
        ledger.move(from, to, item, Quantity(amount), counters.nextTxnId())
    }

    suspend fun burn(at: HolderId, item: ItemKey, amount: Long, reason: SinkKind = SinkKind.HAZARD) {
        ledger.move(at, HolderId.Sink(reason), item, Quantity(amount), counters.nextTxnId())
    }

    suspend fun drain(): Int {
        var total = 0
        while (true) {
            val drained = drainer.drainOnce()
            if (drained == 0) return total
            total += drained
        }
    }

    override fun close() {
        storage.close()
    }
}
