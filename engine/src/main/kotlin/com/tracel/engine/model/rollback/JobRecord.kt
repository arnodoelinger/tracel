package com.tracel.engine.model.rollback

import com.tracel.engine.model.holder.HolderId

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
 * What became of a job that was cut short. [unsure] holders may have too much or too little.
 */
public class Recovered(
    public val id: RollbackJobId,
    public val end: End,
    public val by: HolderId?,
    public val unsure: Set<HolderId> = emptySet(),
) {
    public enum class End { FINISHED, TAKEN_BACK, UNDONE, RENEWED, WAITS }
}
