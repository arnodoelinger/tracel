package com.tracel.engine.log

import com.tracel.engine.log.lookup.HistoryWalk
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.transaction.TxnId

/**
 * The append-only record of material moving: every [Transaction] the ledger ever committed.
 */
public interface TransactionLog {
    /**
     * Appends [transaction]. Throws if one with the same id is already there, because
     * the log never overwrites.
     */
    public suspend fun append(transaction: Transaction)

    /**
     * The transaction with [id], or `null` if there is none.
     */
    public suspend fun find(id: TxnId): Transaction?

    /**
     * Transactions that [filter] lets through, newest first, after its offset
     * and up to its limit.
     */
    public suspend fun query(filter: LookupFilter): List<Transaction>

    /**
     * What [filter] finds, newest first by millis then sequence, strictly below
     * ([belowMillis], [belowSeq]), each transaction whole.
     */
    public suspend fun walk(
        filter: LookupFilter,
        belowMillis: Long = Long.MAX_VALUE,
        belowSeq: Long = Long.MAX_VALUE,
    ): HistoryWalk<Transaction>

    /**
     * Every item key a transaction has ever moved, each once.
     */
    public suspend fun itemKeys(): List<ItemKey>

    /**
     * The lots the transaction at [seq] moved, with what each moved of them; empty if
     * there is no such transaction.
     */
    public suspend fun lotsAt(seq: Seq): List<FlowLot> = lotsAtAll(listOf(seq))[seq].orEmpty()

    /**
     * [lotsAt] for many transactions at once. A transaction that moved no lots is absent.
     */
    public suspend fun lotsAtAll(seqs: List<Seq>): Map<Seq, List<FlowLot>>
}
