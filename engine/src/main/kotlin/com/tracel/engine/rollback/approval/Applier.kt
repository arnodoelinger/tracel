package com.tracel.engine.rollback.approval


/**
 * Carries out what an [Approver] has agreed to. It asks no more questions.
 */
internal fun interface Applier<in Approved, out Outcome> {
    /**
     * Apply what an [Approver] has agreed to.
     */
    suspend fun apply(order: Approved): Outcome
}
