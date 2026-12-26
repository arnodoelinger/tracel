package com.tracel.platform.common.shadow

import com.tracel.api.world.LookupArea
import com.tracel.platform.common.lookup.WorldLook
import kotlinx.coroutines.Deferred

/**
 * [WorldLook] that only knows what [genesis] finds: for a platform where
 * nothing changes unseen.
 */
public class GenesisLook(private val genesis: GenesisAudit?) : WorldLook by WorldLook.None {
    override fun before(area: LookupArea): Deferred<Unit>? = genesis?.request(area)
}
