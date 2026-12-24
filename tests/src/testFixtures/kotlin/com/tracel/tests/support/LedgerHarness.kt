package com.tracel.tests.support

import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.repository.memory.InMemoryLotRepository
import com.tracel.engine.log.memory.InMemoryTransactionLog
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.rollback.Lease
import com.tracel.engine.model.rollback.LeaseAcquisition
import com.tracel.engine.model.rollback.Reservation
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackOutcome
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.UndoOutcome
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.rollback.job.record.memory.InMemoryRollbackJobs
import com.tracel.engine.rollback.journal.memory.InMemoryLedgerJournal
import com.tracel.engine.rollback.lease.memory.InMemoryLeases
import com.tracel.engine.rollback.ledger.LedgerJournal
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.engine.rollback.ledger.apply.RollbackWriter
import com.tracel.engine.rollback.ledger.plan.LotPlanner
import com.tracel.engine.rollback.ledger.undo.UndoLedger
import com.tracel.engine.rollback.ledger.undo.UndoWriter

class LedgerHarness {
    val repo: InMemoryLotRepository = InMemoryLotRepository()
    val ledger: LotLedger = LotLedger(repo)
    val leases: InMemoryLeases = InMemoryLeases()
    val log: InMemoryTransactionLog = InMemoryTransactionLog()
    val jobs: InMemoryRollbackJobs = InMemoryRollbackJobs()

    private var nextTxnRaw = 1L
    private var nextSeqRaw = 1L
    private var nextJobRaw = 1L

    fun nextTxn(): TxnId = TxnId(nextTxnRaw++)
    fun nextSeq(): Seq = Seq(nextSeqRaw++)
    fun nextJob(): RollbackJobId = RollbackJobId(nextJobRaw++)

    suspend fun mint(at: HolderId, item: ItemKey, amount: Long): Lot =
        ledger.mint(at, item, Quantity(amount), nextTxn())

    suspend fun move(from: HolderId, to: HolderId, item: ItemKey, amount: Long) {
        ledger.move(from, to, item, Quantity(amount), nextTxn())
    }

    suspend fun burn(at: HolderId, item: ItemKey, amount: Long, reason: SinkKind = SinkKind.HAZARD) {
        ledger.move(at, HolderId.Sink(reason), item, Quantity(amount), nextTxn())
    }

    suspend fun craft(at: HolderId, input: ItemKey, used: Long, output: ItemKey, produced: Long) {
        ledger.craft(
            listOf(Ingredient(at, input, Quantity(used))),
            Product(at, output, Quantity(produced)),
            nextTxn(),
        )
    }

    suspend fun count(at: HolderId, item: ItemKey): Long = ledger.totalOf(at, item)

    suspend fun census(item: ItemKey): Long = ledger.census(item)

    fun planner(
        structural: Boolean = true,
        vanished: Set<HolderId> = emptySet(),
        maxTransformDepth: Int = 32,
    ): LotPlanner = LotPlanner(
        repo,
        maxTransformDepth = maxTransformDepth,
        vanished = vanished,
        structural = structural,
    )

    fun rollbackLedger(
        journal: LedgerJournal = InMemoryLedgerJournal(),
        ledger: LotLedger = this.ledger,
    ): RollbackLedger = RollbackLedger(
        ledger = ledger,
        leases = leases,
        writer = RollbackWriter(
            ledger = ledger,
            log = log,
            journal = journal,
            nextTxnId = ::nextTxn,
            nextSeq = ::nextSeq,
        ),
    )

    fun undoLedger(
        journal: LedgerJournal = InMemoryLedgerJournal(),
        ledger: LotLedger = this.ledger,
    ): UndoLedger = UndoLedger(
        jobs = jobs,
        ledger = ledger,
        leases = leases,
        journal = journal,
        writer = UndoWriter(
            ledger = ledger,
            log = log,
            journal = journal,
            nextTxnId = ::nextTxn,
            nextSeq = ::nextSeq,
        ),
    )

    /**
     * Applies [plan] as it is, with no planning before it.
     */
    suspend fun apply(job: RollbackJobId, plan: RollbackPlan, target: RollbackTarget) {
        val _ = rollbackLedger().apply(Reservation.Granted(job, acquireLease(job, plan), plan), target)
    }

    suspend fun rollback(roots: List<LotId>, target: RollbackTarget): AppliedRollback {
        val job = nextJob()
        val outcome = rollbackLedger().run(job, roots, target, jobs)
        return AppliedRollback(
            job,
            (outcome as? RollbackOutcome.Applied ?: error("rollback not applied: $outcome")).plan
        )
    }

    suspend fun rollback(roots: List<LotId>, to: HolderId): AppliedRollback =
        rollback(roots, RollbackTarget.Uniform(to))

    suspend fun undo(job: RollbackJobId): UndoOutcome.Undone =
        undoLedger().undo(job) as? UndoOutcome.Undone ?: error("undo of $job did not run")

    suspend fun acquireLease(job: RollbackJobId, plan: RollbackPlan): Lease =
        when (val acquisition = leases.acquire(job, plan.touchedLots)) {
            is LeaseAcquisition.Granted -> acquisition.lease
            is LeaseAcquisition.Denied -> error("lease denied for job $job: ${acquisition.conflicts}")
        }
}

class AppliedRollback(val job: RollbackJobId, val plan: RollbackPlan)
