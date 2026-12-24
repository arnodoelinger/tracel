package com.tracel.engine.rollback.ledger

import com.tracel.engine.log.TransactionLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.transaction.TxnId

/**
 * Logs what a job did to the ledger, in transactions of a size the log can take.
 */
internal class LedgerLog(
    private val log: TransactionLog,
    private val cause: CauseKind,
    private val nextTxnId: suspend () -> TxnId,
    private val nextSeq: suspend () -> Seq,
) {
    /**
     * [first] is the transaction the [flows] were applied under.
     *
     * What does not fit into it goes on in new ones.
     */
    suspend fun write(first: TxnId, flows: List<Flow>) {
        for ([index, part] in flows.chunked(MAX_FLOWS).withIndex()) {
            log.append(
                Transaction(
                    id = if (index == 0) first else nextTxnId(),
                    seq = nextSeq(),
                    epochMillis = System.currentTimeMillis(),
                    cause = cause,
                    causedBy = null,
                    flows = part,
                )
            )
        }
    }

    companion {
        private const val MAX_FLOWS = 8192
    }
}
