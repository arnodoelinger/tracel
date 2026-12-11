package com.tracel.engine.rollback.material.spill

import com.tracel.engine.balance.InventoryDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos

/**
 * One overflowed stack, on the ground, waiting for the ledger to be told where it went.
 */
public class Spill(public val holder: HolderId, public val delta: InventoryDelta, public val at: BlockPos)
