package com.tracel.model.rollback

import com.tracel.annotations.Stored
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
 * How far a job has got, as long as a crash could still take some of it back.
 */
@Stored
public enum class JobStage {
    BEGUN,
    READY,
    UNDOING,
    DONE,
    UNDONE,
}

/**
 * A job a crash could still take a part of.
 */
public data class CutShort(public val id: RollbackJobId, public val stage: JobStage)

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
