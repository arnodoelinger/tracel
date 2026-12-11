package com.tracel.engine.rollback.result.report

import com.tracel.model.world.BlockPos

/**
 * Skipped step of rollback.
 */
public data class SkippedStep(val at: BlockPos, val reason: String)
