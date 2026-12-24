package com.tracel.engine.rollback.foreign

import com.tracel.engine.model.rollback.ForeignStep

/**
 * What owners of [ForeignStep]s were told, kept across restarts.
 */
public interface ForeignSteps {
    /**
     * Keeps [steps] that are not kept yet, before a rollback that may take them back runs.
     */
    public suspend fun stage(steps: List<ForeignStep>)

    /**
     * Notes that rollback [job] took back the steps at [seqs].
     */
    public suspend fun bind(job: Long, seqs: LongArray)

    /**
     * The steps rollback [job] took back.
     */
    public suspend fun ofJob(job: Long): List<ForeignStep>

    /**
     * Every step of [kind].
     */
    public suspend fun ofKind(kind: String): List<ForeignStep>

    /**
     * Notes that the owner of the step at [seq] was told [undone], for the [generation]th time.
     */
    public suspend fun told(seq: Long, undone: Boolean, generation: Int)
}
