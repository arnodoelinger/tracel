package com.tracel.engine.rollback.material.spill

import com.tracel.model.flow.HolderDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos

/**
 * One overflowed stack, on the ground, waiting for the ledger to be told where it went.
 */
public class Spill(public val holder: HolderId, public val delta: HolderDelta, public val at: BlockPos)
