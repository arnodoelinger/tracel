package com.tracel.platform.paper.api

import com.tracel.api.actor.Actor
import com.tracel.api.admin.Admin
import com.tracel.api.history.HistoryReads
import com.tracel.api.rollback.Rollbacks
import com.tracel.model.holder.HolderId
import com.tracel.platform.paper.api.admin.TracelAdmin
import com.tracel.platform.paper.api.read.HistoryRows
import com.tracel.platform.paper.api.read.TracelReads
import com.tracel.platform.paper.api.rollback.TracelRollbacks
import com.tracel.platform.paper.services.TracelServices

private const val SIGNER = "Tracel"

/**
 * What `/tracel` talks to: the same reads and rollbacks every plugin gets,
 * with no grant to ask for. The commands are the API's first customer, so what
 * they cannot do through it is a hole in it.
 */
internal class CommandApi(private val services: TracelServices) {
    private val rows: HistoryRows = HistoryRows(services)

    val admin: Admin = TracelAdmin(services, SIGNER)
    val reads: HistoryReads = TracelReads(services, rows)

    /**
     * Rollbacks signed as [by], a player or the console (`null`).
     *
     * With [confirmed] the sender has agreed to bring back more entities than the limit.
     */
    fun rollbacks(by: Actor.Player?, confirmed: Boolean = false): Rollbacks = TracelRollbacks(
        services, SIGNER, { true }, services.borrows, by = by?.let { HolderId.Player(it.uuid) }, confirmed = confirmed, anywhere = true,
    )
}
