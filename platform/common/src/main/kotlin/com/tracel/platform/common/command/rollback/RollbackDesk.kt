package com.tracel.platform.common.command.rollback

import com.tracel.api.history.HistoryQuery
import com.tracel.api.item.ItemHolder
import com.tracel.api.result.Result
import com.tracel.api.rollback.PlannedBlock
import com.tracel.api.rollback.RollbackApplied
import com.tracel.api.rollback.RollbackError
import com.tracel.api.rollback.RollbackJobId
import com.tracel.api.rollback.RollbackSpec
import com.tracel.api.rollback.RollbackUndone
import com.tracel.api.rollback.UndoPreview
import com.tracel.platform.common.command.tree.Caller
import net.kyori.adventure.text.Component

/**
 * The rollbacks of a platform, each signed as whoever ran the command.
 */
public interface RollbackDesk {
    /**
     * Takes back what [query] finds.
     */
    public suspend fun rollback(
        caller: Caller,
        query: HistoryQuery,
        build: RollbackSpec.() -> Unit,
    ): Result<RollbackApplied, RollbackError>

    /**
     * The last rollback of [caller] that can be undone.
     */
    public suspend fun latest(caller: Caller): RollbackJobId?

    /**
     * What undoing [job] would change.
     */
    public suspend fun undoPreview(caller: Caller, job: RollbackJobId): Result<UndoPreview, RollbackError>

    /**
     * Takes [job] back.
     */
    public suspend fun undo(caller: Caller, job: RollbackJobId): Result<RollbackUndone, RollbackError>

    /**
     * Shows [caller] what [changes] would look like, for [seconds].
     *
     * Says how many blocks that is.
     */
    public fun show(caller: Caller, changes: List<PlannedBlock>, seconds: Int): Int

    /**
     * [holder] in words.
     */
    public fun describe(holder: ItemHolder): Component
}
