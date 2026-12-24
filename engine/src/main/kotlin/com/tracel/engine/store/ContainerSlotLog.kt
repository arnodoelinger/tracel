package com.tracel.engine.store

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey

/**
 * What sat in which slot of a container, as it was every time somebody looked.
 *
 * Quantities live in the ledger and are blind to slots, so this is what a restore
 * reads to put things back where they were.
 */
public interface ContainerSlotLog {
    /**
     * Records what each occupied slot of [holder] held, and how much, as it was at [epochMillis].
     */
    public suspend fun record(holder: HolderId, epochMillis: Long, slots: Map<Int, Pair<ItemKey, Long>>)

    /**
     * The newest layout [holder] had at or before [asOfMillis], or `null` if none qualifies.
     * Looks through at most [limit] recorded layouts, newest first, before giving up.
     */
    public suspend fun layoutAt(holder: HolderId, asOfMillis: Long, limit: Int = 64): Map<Int, Pair<ItemKey, Long>>?
}
