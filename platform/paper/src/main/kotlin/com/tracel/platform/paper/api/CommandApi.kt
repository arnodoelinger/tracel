package com.tracel.platform.paper.api

import com.tracel.api.actor.Actor
import com.tracel.api.admin.Admin
import com.tracel.api.history.HistoryReads
import com.tracel.api.rollback.Rollbacks
import com.tracel.engine.actor.ActorFacts as StoredActors
import com.tracel.engine.ledger.ItemForms
import com.tracel.model.holder.HolderId
import com.tracel.platform.paper.api.read.HistoryRows
import com.tracel.platform.paper.api.read.TracelReads
import com.tracel.platform.paper.capture.CaptureQueues

/**
 * What `/tracel` talks to: the same reads and rollbacks every plugin gets,
 * with no grant to ask for. The commands are the API's first customer, so what
 * they cannot do through it is a hole in it.
 */
internal class CommandApi(
    itemForms: ItemForms,
    actors: StoredActors,
    captures: CaptureQueues,
    rows: HistoryRows,
    val admin: Admin,
    private val rollbacksBy: (player: HolderId.Player?, confirmed: Boolean) -> Rollbacks,
) {
    val reads: HistoryReads = TracelReads(
        itemForms = itemForms,
        actors = actors,
        captures = captures,
        rows = rows,
    )

    /**
     * Rollbacks signed as [by], a player or the console (`null`).
     *
     * With [confirmed] the sender has agreed to bring back more entities than the limit.
     */
    fun rollbacks(by: Actor.Player?, confirmed: Boolean = false): Rollbacks =
        rollbacksBy(by?.let { HolderId.Player(it.uuid) }, confirmed)
}
