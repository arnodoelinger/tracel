package com.tracel.engine.capture

import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.HolderDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.world.ActionKind
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockEdit
import com.tracel.model.world.block.BlockEdits

/**
 * What a listener actually calls to record something.
 */
public interface CaptureGate {
    /**
     * A quantity of one item key moving between two holders.
     *
     * The whole hot path, in one call.
     */
    public fun move(
        cause: CauseKind,
        causedBy: HolderId?,
        epochMillis: Long,
        itemKey: ItemKey,
        from: HolderId,
        to: HolderId,
        quantity: Long,
    ): Boolean

    /**
     * One unbalanced delta: a mint or a burn the balancer will pair against
     * a source or a sink.
     */
    public fun single(
        cause: CauseKind,
        causedBy: HolderId?,
        epochMillis: Long,
        itemKey: ItemKey,
        holder: HolderId,
        delta: Long,
    ): Boolean

    /**
     * A diff's worth of deltas. The list is the caller's; nothing here keeps
     * a reference to it.
     */
    public fun many(cause: CauseKind, causedBy: HolderId?, epochMillis: Long, deltas: List<HolderDelta>): Boolean

    /**
     * Block edits that carry no extras. Returns `false` for anything else,
     * so the caller goes [parkedBlocks].
     */
    public fun blocks(
        cause: CauseKind,
        action: ActionKind,
        causedBy: HolderId?,
        epochMillis: Long,
        world: WorldId,
        edits: List<BlockEdit>,
    ): Boolean

    /**
     * Block edits the fast path cannot carry.
     */
    public fun parkedBlocks(edits: BlockEdits): Boolean

    /**
     * Item deltas that carry a place.
     */
    public fun parkedDeltas(placed: PlacedDeltas): Boolean

    /**
     * Everything [from] held went to [to].
     */
    public fun release(cause: CauseKind, causedBy: HolderId?, epochMillis: Long, from: HolderId, to: HolderId): Boolean
}

/**
 * Item deltas with the place they happened, which a capture slot has no room for.
 *
 * Parked beside the queue, in turn.
 */
public class PlacedDeltas(
    public val deltas: List<HolderDelta>,
    public val epochMillis: Long,
    public val cause: CauseKind,
    public val causedBy: HolderId?,
    public val at: BlockPos,
)
