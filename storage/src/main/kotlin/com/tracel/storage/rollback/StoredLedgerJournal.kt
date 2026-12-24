package com.tracel.storage.rollback

import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.rollback.ledger.LedgerJournal
import com.tracel.storage.TracelStorage
import com.tracel.storage.codec.KeyReader
import com.tracel.storage.codec.Keys
import com.tracel.storage.codec.Scalar
import com.tracel.storage.codec.Tag
import com.tracel.storage.util.eachRow
import java.lang.foreign.MemorySegment

/**
 * Which steps of which job have already run.
 */
class StoredLedgerJournal(private val storage: TracelStorage, private val kind: Byte) : LedgerJournal {
    override suspend fun markCompleted(job: RollbackJobId, stepIndex: Int) {
        storage.write { put(Tag.APPLIED[kind, job.raw, stepIndex], EMPTY) }
    }

    override suspend fun markCompleted(job: RollbackJobId, from: Int, until: Int) {
        if (until <= from) return
        if (until == from + 1) return markCompleted(job, from)
        storage.write { put(Tag.APPLIED[kind, job.raw, from], Scalar.int(until)) }
    }

    override suspend fun isCompleted(job: RollbackJobId, stepIndex: Int): Boolean = storage.read {
        var hit = false
        eachRow(Tag.APPLIED[kind, job.raw]) { cursor ->
            val first = KeyReader.u32(cursor.key(), 10)
            if (first <= stepIndex && stepIndex < untilOf(first, cursor.value())) hit = true
        }
        hit
    }

    private fun untilOf(first: Int, value: MemorySegment): Int =
        if (value.byteSize() == 0L) first + 1 else Scalar.asInt(value)

    companion {
        fun forRollback(storage: TracelStorage): StoredLedgerJournal = StoredLedgerJournal(storage, Keys.PROGRESS_ROLLBACK)

        fun forUndo(storage: TracelStorage): StoredLedgerJournal = StoredLedgerJournal(storage, Keys.PROGRESS_INVOLUTION)

        private val EMPTY = ByteArray(0)
    }
}
