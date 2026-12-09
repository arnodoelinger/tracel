package com.tracel.engine.rollback.job.record

import com.tracel.engine.rollback.plan.RollbackPlan
import com.tracel.engine.rollback.plan.RollbackTarget
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.RollbackJobId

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
