package com.tracel.engine.rollback.structure.block.write

import com.tracel.engine.rollback.structure.StructureStep

/**
 * Block write outcome.
 */
public sealed interface Outcome

/**
 * The write went through.
 */
public data class Applied(val step: StructureStep.SetBlock, val differed: Boolean = false) : Outcome

/**
 * The write was skipped outright — nothing landed, [reason] says why.
 */
public data class Refused(val reason: String) : Outcome

/**
 * Already what the rollback wants.
 */
public data object Unchanged : Outcome
