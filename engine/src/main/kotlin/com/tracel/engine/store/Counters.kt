package com.tracel.engine.store

import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.transaction.TxnId

/**
 * Durable ID allocation.
 */
public interface Counters {
    public val seqIssued: Long

    /**
     * @return a new transaction ID.
     */
    public suspend fun nextTxnId(): TxnId

    /**
     * @return a new sequence number.
     */
    public suspend fun nextSeq(): Seq

    /**
     * @return the first of [count] consecutive new sequence numbers.
     */
    public suspend fun nextSeqRange(count: Int): Seq

    /**
     * @return a new rollback job ID.
     */
    public suspend fun nextRollbackJobId(): RollbackJobId

    /**
     * @return the transaction ID the next [nextTxnId] would hand out, without taking it.
     */
    public suspend fun peekTxnId(): Long
}
