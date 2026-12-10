package com.tracel.engine.rollback.structure.entity

import java.util.*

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
     * Refure to despawn.
     */
    public data class Refused(val reason: String) : Despawn
}
