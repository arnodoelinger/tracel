package com.tracel.engine.rollback.material.census

import com.tracel.model.holder.HolderId
import java.util.*

/**
 * Entity-named holders.
 */
public class EntityCensus(
    public val at: Map<UUID, HolderId.Block>,
    public val missing: Set<UUID>,
    public val trackerNeeded: Set<UUID>,
) {
    companion {
        public val empty: EntityCensus = EntityCensus(emptyMap(), emptySet(), emptySet())
    }
}
