package com.tracel.engine.rollback.foreign

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.RolledBack
import com.tracel.model.rollback.ForeignStep
import kotlinx.coroutines.CoroutineScope

/**
 * What taking back records that live outside the world needs from addons
 * the rest of it is [ForeignRestoration].
 */
public interface ForeignWorld {
    public val rolledBack: RolledBack
    public val steps: ForeignSteps
    public val scope: CoroutineScope

    /**
     * Whether an addon that takes back events of [kind] is installed.
     */
    public fun isInstalled(kind: String): Boolean

    /**
     * Tells the addon of [kind] that step [id] of [job] is [undone] or done again,
     * and calls [done] with whether it took it. `false` at once if there is no such addon.
     */
    public fun tell(
        kind: String,
        undone: Boolean,
        id: String,
        job: Long?,
        text: String,
        done: (Boolean) -> Unit,
    ): Boolean

    /**
     * [filter] with a custom item name turned into the item keys it stands for,
     * where an addon knows them.
     */
    public suspend fun lens(filter: LookupFilter): LookupFilter

    /**
     * Every event [filter] reaches that an addon takes back, held or not.
     */
    public suspend fun reversibleIn(filter: LookupFilter): List<ForeignStep>
}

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
