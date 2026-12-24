package com.tracel.engine.capture

import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockEdits

/**
 * The quick way to storage.
 *
 * Everything here returns `false` when the event did not get in.
 */
public interface CaptureGate {
    /**
     * [count] of [item] went from one holder to another. The whole hot path, in one call.
     */
    public fun move(deed: Deed, item: ItemKey, count: Long, from: HolderId, to: HolderId): Boolean

    /**
     * A diff's worth of deltas.
     */
    public fun change(deed: Deed, deltas: List<HolderDelta>): Boolean

    /**
     * Everything [from] held went to [to]. There is no room for [Deed.at].
     */
    public fun empty(deed: Deed, from: HolderId, to: HolderId): Boolean

    /**
     * Block edits that carry no extras. Returns `false` for anything else,
     * so the caller goes [parkedBlocks].
     */
    public fun blocks(deed: Deed, action: ActionKind, world: WorldId, edits: List<BlockEdit>): Boolean

    /**
     * Block edits the fast path cannot carry.
     */
    public fun parkedBlocks(edits: BlockEdits): Boolean
}
