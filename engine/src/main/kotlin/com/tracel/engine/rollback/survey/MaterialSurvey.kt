package com.tracel.engine.rollback.survey

import com.tracel.engine.rollback.plan.RollbackPlan
import com.tracel.engine.rollback.plan.RollbackTarget
import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotId

/**
 * Everything the material half of a plan needs, worked out on its own thread.
 */
public data class MaterialSurvey(
    val plan: RollbackPlan,
    val target: RollbackTarget,
    val roots: List<LotId>,
    val vanished: Set<HolderId>,
    val witness: Long?,
    val placedAndUnreachable: Int = 0,
)

public val NO_MATERIAL: MaterialSurvey = MaterialSurvey(
    RollbackPlan(emptyList()),
    RollbackTarget.PerRoot(emptyMap()),
    emptyList(),
    emptySet(),
    null,
)
