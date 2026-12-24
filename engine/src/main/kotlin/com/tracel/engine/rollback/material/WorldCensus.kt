package com.tracel.engine.rollback.material

import com.tracel.engine.model.holder.HolderId
import java.util.*

/**
 * All planning needs from the live world: which uuid holders are already gone.
 */
public interface WorldCensus {
    /**
     * One global pass. The planner uses it so vanished lots are compensated, not taken.
     */
    public suspend fun vanishedEntities(holders: Set<HolderId>): Set<HolderId>
}
