package com.tracel.platform.paper.api

import com.tracel.api.actor.Actor
import com.tracel.api.admin.Admin
import com.tracel.api.history.HistoryReads
import com.tracel.api.rollback.Rollbacks
import com.tracel.api.scrub.Scrubbing
import com.tracel.engine.ledger.ItemForms
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.paper.api.read.HistoryRows
import com.tracel.platform.paper.api.read.TracelReads
import com.tracel.platform.paper.api.scrub.PlayerScrubbing
import com.tracel.platform.paper.capture.CaptureQueues
import com.tracel.platform.paper.command.scrub.Scrubs
import com.tracel.engine.store.ActorFacts as StoredActors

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
    scrubs: Scrubs,
    val admin: Admin,
    private val rollbacksBy: (player: HolderId.Player?) -> Rollbacks,
) {
    val reads: HistoryReads = TracelReads(
        itemForms = itemForms,
        actors = actors,
        captures = captures,
        rows = rows,
    )
    val scrubbing: Scrubbing = PlayerScrubbing(scrubs, reads)

    /**
     * Rollbacks signed as [by], a player or the console (`null`).
     */
    fun rollbacks(by: Actor.Player?): Rollbacks = rollbacksBy(by?.let { HolderId.Player(it.uuid) })
}
