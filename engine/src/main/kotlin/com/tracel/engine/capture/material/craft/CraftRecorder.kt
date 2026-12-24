package com.tracel.engine.capture.material.craft

import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.unexplainedBy
import com.tracel.engine.ledger.craftFlows
import com.tracel.engine.log.WearLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.lot.WearMark
import com.tracel.engine.model.transaction.Transaction

/**
 * Books a player's craft and everything else the same click did.
 */
public class CraftRecorder(
    private val recorder: Recorder,
    private val differ: SnapshotDiffer,
    private val wear: WearLog,
    private val mintable: (HolderId) -> Boolean,
) {
    /**
     * Call it inside one unit of work.
     */
    public suspend fun record(deed: Deed, craft: PlayerCraft) {
        val changes = craft.changes ?: differ.diff(craft.player, craft.pockets)
        val product = craft.productAmong(changes)
        val making = if (product == null) emptyList() else craftFlows(craft.ingredients, product)
        val throwing = craft.throwing(product)

        // Made, then thrown: a pile is taken from what the craft gave
        if (product != null) recordProduct(deed, craft, product)
        recorder.book(Deed(CauseKind.PLAYER_ACTION, craft.player, deed.at, deed.millis), throwing, mintable)

        // Empty buckets, a stack picked up in the same tick
        recorder.record(deed, changes.unexplainedBy(making + throwing, craft.player), mintable)
    }

    private suspend fun recordProduct(deed: Deed, craft: PlayerCraft, product: Product) {
        val lot = recorder.craft(deed, craft.ingredients, product)?.madeLot() ?: return
        val damage = craft.damage ?: return
        wear.record(WearMark(lot, deed.millis, damage, damage))
    }
}

private fun PlayerCraft.throwing(product: Product?): List<Flow> =
    thrown.filter { !looksMade(it) || it.itemKey == product?.itemKey }.map { pile ->
        Flow(
            itemKey = pile.itemKey,
            quantity = Quantity(pile.delta),
            source = player,
            destination = pile.holder,
            kind = FlowKind.MOVE,
        )
    }

private fun Transaction.madeLot(): LotId? =
    if (flows.last().kind == FlowKind.TRANSFORM_OUT) lots.last().lotId else null
