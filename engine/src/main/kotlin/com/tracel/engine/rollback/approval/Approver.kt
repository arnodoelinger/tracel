package com.tracel.engine.rollback.approval


/**
 * Decides whether what was [asked][approve] may go into the world, and makes everything ready for it.
 */
internal interface Approver<in Asked, out Approved, Outcome> {
    /**
     * Has [applier] carry out what was approved, while everything is still held ready.
     *
     * @return what came of that, or why it was refused.
     */
    suspend fun approve(asked: Asked, applier: Applier<Approved, Outcome>): Outcome
}
