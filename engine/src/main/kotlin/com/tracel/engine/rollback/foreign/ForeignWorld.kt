package com.tracel.engine.rollback.foreign

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.rollback.ForeignStep

/**
 * What taking back records that live outside the world needs from addons.
 * The rest of it is [com.tracel.engine.rollback.foreign.apply.ForeignRestoration].
 */
public interface ForeignWorld {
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
