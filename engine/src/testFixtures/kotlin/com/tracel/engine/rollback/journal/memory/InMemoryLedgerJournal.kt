package com.tracel.engine.rollback.journal.memory

import com.tracel.annotations.RunsOn
import com.tracel.annotations.SingleWriter
import com.tracel.annotations.ThreadContext
import com.tracel.engine.common.SingleWriterGuard
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.rollback.ledger.LedgerJournal

@SingleWriter
@RunsOn(ThreadContext.STORAGE)
class InMemoryLedgerJournal : LedgerJournal {
    private val writer = SingleWriterGuard()
    private val completed = mutableMapOf<RollbackJobId, MutableSet<Int>>()

    override suspend fun markCompleted(job: RollbackJobId, stepIndex: Int) {
        writer.checkIn()
        completed.getOrPut(job) { mutableSetOf() }.add(stepIndex)
    }

    override suspend fun isCompleted(job: RollbackJobId, stepIndex: Int): Boolean =
        completed[job]?.contains(stepIndex) == true
}
