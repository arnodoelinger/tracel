package com.tracel.engine.rollback.job

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.rollback.ledger.undo.UndoSteps

/**
 * Storage port for [RollbackJobRecord]s, what [UndoSteps] needs to reverse a job.
 *
 * It also keeps the undo stack, which is the only reason anyone ever has to know a job number.
 * Asking an admin to read one off a chat line and type it back is not a user interface; asking
 * them to say "undo that" is! [undoable] is what makes the second one possible.
 */
public interface RollbackJobs {
    public val depth: Int get() = UNDO_DEPTH

    /**
     * Persists a finished job and pushes it on the undo stack, unless it is there already.
     */
    public suspend fun save(record: RollbackJobRecord)

    /**
     * Writes down what a job is about to do, before it does it.
     *
     * Not on the undo stack until [finish].
     */
    public suspend fun begin(record: RollbackJobRecord)

    /**
     * Does what [begin] does with [steps], short of writing them.
     */
    public suspend fun rehearse(steps: List<StructureStep>)

    /**
     * Everything [id] needs to be finished after a crash is on disk: from here on
     * the ledger may move.
     */
    public suspend fun ready(id: RollbackJobId)

    /**
     * Completes what [begin] started, with the steps of [planned] that were really done.
     */
    public suspend fun finish(planned: RollbackJobRecord, create: List<StructureStep>, destroy: List<StructureStep>)

    /**
     * Job [id] is about to be undone; [undone] ends that, or [stays] if nothing came of it.
     */
    public suspend fun undoing(id: RollbackJobId)

    /**
     * Job [id] was not undone after all.
     */
    public suspend fun stays(id: RollbackJobId)

    /**
     * Takes [id] off the undo stack. Its record stays until the world is saved
     * without it, see [settled].
     */
    public suspend fun undone(id: RollbackJobId)

    /**
     * Jobs the world on disk may have only a part of, or nothing at all, and how far each has got.
     */
    public suspend fun cutShort(): Map<RollbackJobId, RollbackStatus>

    /**
     * The world on disk has all of job [id] as it was at [status]. Nothing happens if it has got further since.
     */
    public suspend fun settled(id: RollbackJobId, status: RollbackStatus)

    /**
     * Job by [id], while its record is kept: [markUndone] and eviction
     * past [depth] forget it.
     */
    public suspend fun find(id: RollbackJobId): RollbackJobRecord?

    /**
     * Ids on anyone's undo stack, newest first, at most [limit].
     */
    public suspend fun undoable(limit: Int = 1): List<RollbackJobId>

    /**
     * Ids on [by]'s own undo stack, newest first, at most [limit].
     */
    public suspend fun undoableBy(by: HolderId?, limit: Int = 1): List<RollbackJobId>

    /**
     * [by]'s most recent job that has not been undone.
     */
    public suspend fun latestBy(by: HolderId?): RollbackJobId? = undoableBy(by, limit = 1).firstOrNull()

    /**
     * Whether [id] is on [by]'s own undo stack.
     */
    public suspend fun isUndoableBy(by: HolderId?, id: RollbackJobId): Boolean = id in undoableBy(by, limit = depth)

    /**
     * Whether [id] is still on an undo stack, and so can be undone.
     */
    public suspend fun isUndoable(id: RollbackJobId): Boolean

    /**
     * Takes [id] off the undo stack and forgets its record. An undone job has
     * nothing left to undo.
     */
    public suspend fun markUndone(id: RollbackJobId)

    companion {
        public const val UNDO_DEPTH: Int = 16
    }
}
