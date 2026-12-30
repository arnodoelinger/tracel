package com.tracel.platform.common.rollback

import com.tracel.api.history.HistoryQuery
import com.tracel.api.item.ItemHolder
import com.tracel.api.result.Result
import com.tracel.api.rollback.*
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.api.ActorHolders
import com.tracel.platform.common.command.rollback.RollbackDesk
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.lookup.line.ChangeLinePresenter
import com.tracel.platform.common.rollback.preview.Ghosts
import net.kyori.adventure.text.Component
import java.time.Instant
import java.util.UUID

/**
 * Rollbacks run by command, on the undo stack of the player who ran them; `null` is the console's.
 */
public class PlayerRollbacks(
    private val rollbacksOf: (player: HolderId.Player?) -> Rollbacks,
    private val ghosts: Ghosts,
) : RollbackDesk {
    override suspend fun rollback(
        caller: Caller,
        query: HistoryQuery,
        build: RollbackSpec.() -> Unit,
    ): Result<RollbackApplied, RollbackError> = of(caller).borrow(query.area) {
        rollback(query.since ?: Instant.EPOCH, query.what, build)
    }

    override suspend fun latest(caller: Caller): RollbackJobId? = of(caller).latest()

    override suspend fun undoPreview(caller: Caller, job: RollbackJobId): Result<UndoPreview, RollbackError> = of(caller).undoPreview(job)

    override suspend fun undo(caller: Caller, job: RollbackJobId): Result<RollbackUndone, RollbackError> = of(caller).undo(job)

    override fun show(caller: Caller, changes: List<PlannedBlock>, seconds: Int): Int =
        caller.uuid?.let { ghosts.show(it, changes, seconds) } ?: 0

    override fun describe(holder: ItemHolder): Component = ChangeLinePresenter.holder(ActorHolders.holderId(holder))

    private fun of(caller: Caller): Rollbacks = rollbacksOf(caller.uuid?.let(HolderId::Player))
}
