package com.tracel.model.world.block

import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.world.ActionKind
import com.tracel.model.world.BlockPos

/**
 * One cell going from the shape it had to the shape it has, [at] its place in the world.
 */
public data class BlockEdit(
    public val at: BlockPos,
    public val before: BlockShape,
    public val after: BlockShape,
)

/**
 * Block edits that happened together: one [action], for one [cause], by one [causedBy]
 * (nobody, if the world did it), all at [epochMillis]. A blast or a push is one of these
 * however many cells it touched.
 */
public data class BlockEdits(
    public val action: ActionKind,
    public val cause: CauseKind,
    public val causedBy: HolderId?,
    public val epochMillis: Long,
    public val edits: List<BlockEdit>,
)
