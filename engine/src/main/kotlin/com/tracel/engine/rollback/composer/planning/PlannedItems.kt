package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackTarget

/**
 * Everything the material half of a plan needs.
 */
internal class PlannedItems(
    val plan: RollbackPlan,
    val target: RollbackTarget,
    val roots: List<LotId>,
    val vanished: Set<HolderId>,
    val witness: Long?,
    val placedAndUnreachable: Int = 0,
) {
    companion {
        val none: PlannedItems = PlannedItems(
            plan = RollbackPlan(emptyList()),
            target = RollbackTarget.PerRoot(emptyMap()),
            roots = emptyList(),
            vanished = emptySet(),
            witness = null,
        )
    }
}
