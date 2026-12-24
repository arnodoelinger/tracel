package com.tracel.engine.model.lot

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.transaction.TxnId

/**
 * How a lot's life continued after it was created — the edges that turn
 * individual lots into the provenance graph.
 */
public sealed interface LotEdge {
    public val child: LotId
    public val parent: LotId
    public val quantity: Quantity

    /**
     * [parent] was partly withdrawn: it retires, replaced by [child] (the taken share) and a sibling (the rest).
     */
    public data class Split(
        override val child: LotId,
        override val parent: LotId,
        override val quantity: Quantity,
    ) : LotEdge

    /**
     * [parent] was consumed as a crafting ingredient; [child] is the crafted
     * output. [producedAt] is where the output landed at the moment of
     * crafting.
     */
    public data class Transform(
        override val child: LotId,
        override val parent: LotId,
        override val quantity: Quantity,
        public val craftedBy: TxnId,
        public val producedAt: HolderId,
    ) : LotEdge

    /**
     * [child] is a rollback mint standing in for [parent], which could not be physically recovered.
     */
    public data class Compensate(
        override val child: LotId,
        override val parent: LotId,
        override val quantity: Quantity,
        public val rollbackJob: RollbackJobId,
    ) : LotEdge
}
