package com.tracel.engine.rollback.origin

import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId

/**
 * The world as it was made, before anybody logged a thing in it.
 */
public interface Origin {
    /**
     * What [region] holds that it was not made with, a tile at a time;
     * without one, all of [world], or every world.
     *
     * A tile nobody could look at is left out, one that is as it was
     * made comes back empty.
     */
    public suspend fun changesIn(world: WorldId?, region: LookupRegion?): List<OriginTile>
}

/**
 * One tile next to how it was made: [blocks] go from what stands there now to what
 * stood there first.
 *
 * [full] are left alone: they hold items, and nothing could bring those back.
 */
public class OriginTile(public val blocks: PackedBlocks, public val full: Set<BlockPos>)
