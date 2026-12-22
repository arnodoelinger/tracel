package com.tracel.model.rollback

import com.tracel.model.holder.HolderId

/**
 * Durable record of a completed or resumable rollback job.
 *
 * Stores the plan and target needed to execute or undo the job later.
 */
public data class RollbackJobRecord(
    public val id: RollbackJobId,

    public val plan: RollbackPlan,

    public val target: RollbackTarget,

    public val create: List<StructureStep> = emptyList(),

    public val destroy: List<StructureStep> = emptyList(),

    public val targetTimeMillis: Long? = null,

    public val executedAtMillis: Long = 0L,

    public val by: HolderId? = null,
)

/**
 * A persist that `RollbackJobRepository.begin` started and `RollbackJobRepository.finish` has still to complete.
 *
 * [record] is what was begun. [fromRun] is how many runs of it were already written, and so where [finish] carries on.
 */
public class SaveHandle(public val record: RollbackJobRecord, public val fromRun: Int)
