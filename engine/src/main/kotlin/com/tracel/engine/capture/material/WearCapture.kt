package com.tracel.engine.capture.material

import com.tracel.engine.capture.Deed
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.log.WearLog
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.WearMark
import com.tracel.engine.model.lot.damageNow
import com.tracel.engine.model.transaction.Transaction

/**
 * A tool wearing down or being repaired, pinned to the lot the ledger holds it as.
 *
 * Nothing moves. The row exists so a rollback reaches the lot the way it reaches any other:
 * by who, when and where.
 */
public class WearCapture(
    private val repo: LotRepository,
    private val recorder: Recorder,
    private val wear: WearLog,
) {
    /**
     * [holder]'s [itemKey] went from [before] damage to [after].
     *
     * @return `null` when [holder] has no lot of [itemKey] to pin the change on.
     */
    public suspend fun record(
        deed: Deed,
        holder: HolderId,
        itemKey: ItemKey,
        before: Int,
        after: Int,
    ): Transaction? = repo.atomically {
        if (before == after) return@atomically null
        val lot = wornLot(holder, itemKey, before) ?: return@atomically null
        wear.record(WearMark(lot, deed.millis, before, after))
        recorder.note(
            deed = deed,
            flows = listOf(Flow(itemKey, Quantity(1), holder, holder, FlowKind.MOVE)),
            lots = listOf(FlowLot(0, lot, Quantity(1))),
        )
    }

    private suspend fun wornLot(holder: HolderId, itemKey: ItemKey, before: Int): LotId? {
        val lots = repo.accountQueue(holder, itemKey).map { it.lot.id }
        if (lots.size <= 1) return lots.firstOrNull()
        val marks = wear.marksOf(lots)
        return lots.firstOrNull { marks[it]?.damageNow == before }
            ?: lots.firstOrNull { it !in marks }
            ?: lots.first()
    }
}
