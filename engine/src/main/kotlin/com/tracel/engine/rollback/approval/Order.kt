package com.tracel.engine.rollback.approval

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.rollback.material.deltas.Deltas

/**
 * Something about to be written into the world, and what it needs for that.
 */
internal interface Order {
    /**
     * All that changes in the world.
     */
    val steps: List<StructureStep>

    /**
     * What every holder gets, or gives up.
     */
    val deltas: Deltas

    /**
     * The steps that bring entities back, among any others.
     */
    val hulls: List<StructureStep>

    /**
     * Who has to hold still meanwhile.
     */
    val frozen: Set<HolderId> get() = deltas.keys
}
