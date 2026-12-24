package com.tracel.engine.model.rollback

import java.util.*

/**
 * Block write outcome.
 */
public sealed interface BlockOutcome {
    /**
     * The write went through exactly as the step has it.
     */
    public data object AsPlanned : BlockOutcome

    /**
     * The write went through; [step] says what stood there really.
     */
    public data class Applied(val step: StructureStep.SetBlock, val differed: Boolean = false) : BlockOutcome

    /**
     * The write was skipped outright — nothing landed, [reason] says why.
     */
    public data class Refused(val reason: String) : BlockOutcome

    /**
     * Already what the rollback wants.
     */
    public data object Unchanged : BlockOutcome
}

/**
 * Despawn status.
 */
public sealed interface Despawn {
    /**
     * Despawn.
     */
    public data class Removed(val uuid: UUID) : Despawn

    /**
     * Nothing to despawn.
     */
    public data object Absent : Despawn

    /**
     * Refused to despawn.
     */
    public data class Refused(val reason: String) : Despawn
}
