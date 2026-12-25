package com.tracel.platform.paper.features.rollback

import com.tracel.api.history.HistoryQuery
import com.tracel.api.item.ItemHolder
import com.tracel.api.result.Res
import com.tracel.api.rollback.*
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.command.rollback.RollbackDesk
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.paper.command.player
import com.tracel.platform.paper.features.history.ActorHolders
import com.tracel.platform.paper.features.lookup.line.ChangeLinePresenter
import net.kyori.adventure.text.Component
import java.time.Instant

/**
 * Rollbacks run by command, on the undo stack of the player who ran them; `null` is the console's.
 */
internal class PlayerRollbacks(
    private val rollbacksOf: (player: HolderId.Player?) -> Rollbacks,
    private val highlights: Highlights,
) : RollbackDesk {
    override suspend fun rollback(
        caller: Caller,
        query: HistoryQuery,
        build: RollbackSpec.() -> Unit,
    ): Res<RollbackApplied, RollbackError> = of(caller).borrow(query.area) {
        rollback(query.since ?: Instant.EPOCH, query.what, build)
    }

    override suspend fun latest(caller: Caller): RollbackJobId? = of(caller).latest()

    override suspend fun undoPreview(caller: Caller, job: RollbackJobId) = of(caller).undoPreview(job)

    override suspend fun undo(caller: Caller, job: RollbackJobId) = of(caller).undo(job)

    override fun show(caller: Caller, changes: List<PlannedBlock>, seconds: Int): Int =
        caller.player?.let { highlights.ghost(it, changes, seconds) } ?: 0

    override fun describe(holder: ItemHolder): Component = ChangeLinePresenter.holder(ActorHolders.holderId(holder))

    private fun of(caller: Caller): Rollbacks = rollbacksOf(caller.uuid?.let(HolderId::Player))
}
