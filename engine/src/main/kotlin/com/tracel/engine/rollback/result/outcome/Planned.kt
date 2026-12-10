package com.tracel.engine.rollback.result.outcome

import com.tracel.engine.log.lookup.LookupRegion
import com.tracel.engine.rollback.foreign.ForeignStep
import com.tracel.engine.rollback.plan.RollbackTarget
import com.tracel.engine.rollback.structure.CompositeRollbackPlan
import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotId

/**
 * Planned, not yet applied rollback.
 */
@Suppress("ArrayInDataClass")
public data class Planned(
    val composite: CompositeRollbackPlan,
    val target: RollbackTarget,
    val roots: List<LotId>,
    val vanished: Set<HolderId> = emptySet(),
    val witness: Long? = null,
    val flushed: Boolean = true,
    val placedAndUnreachable: Int = 0,
    val targetTimeMillis: Long? = null,
    val structural: Boolean = true,
    val covered: Set<HolderId>? = null,
    val by: HolderId? = null,
    val imported: Int = 0,
    val asItStood: LookupRegion? = null,
    val taken: LongArray = LongArray(0),
    val foreign: List<ForeignStep> = emptyList(),
)
