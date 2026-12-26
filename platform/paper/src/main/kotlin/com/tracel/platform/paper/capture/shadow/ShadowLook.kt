package com.tracel.platform.paper.capture.shadow

import com.tracel.api.world.LookupArea
import com.tracel.platform.common.lookup.WorldLook
import com.tracel.platform.common.shadow.GenesisAudit
import kotlinx.coroutines.Deferred

/**
 * [WorldLook] by the shadows of the chunks.
 */
internal class ShadowLook(private val unseen: UnseenChanges?, private val genesis: GenesisAudit?) : WorldLook {
    override fun before(area: LookupArea): Deferred<Unit>? = genesis?.request(area)

    override suspend fun now(area: LookupArea) {
        unseen?.lookNow(area)
    }

    override fun here(area: LookupArea): suspend () -> Unit {
        val found = unseen?.lookHere(area).orEmpty()
        return { unseen?.settleSoon(found) }
    }
}
