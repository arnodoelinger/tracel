package com.tracel.engine.log

import com.tracel.model.world.WorldChange
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape

/**
 * The oldest and newest change at every cell of one world, as columns.
 */
public class BlockEnds(
    public val world: WorldId,
    public val shapes: List<BlockShape>,
    public val size: Int,
    public val cells: LongArray,
    public val oldestBefore: IntArray,
    public val oldestAfter: IntArray,
    public val newestBefore: IntArray,
    public val newestAfter: IntArray,
)

/**
 * What [WorldLog.ends] found.
 */
public class Ends(
    public val blocks: List<BlockEnds>,
    public val entities: List<WorldChange>,
    public val seqs: LongArray,
    public val skipped: Int,
)
