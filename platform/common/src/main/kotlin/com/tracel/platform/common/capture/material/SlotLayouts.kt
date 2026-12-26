package com.tracel.platform.common.capture.material

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.store.ContainerSlotLog
import java.util.concurrent.ConcurrentHashMap

/**
 * Which slot a container's stacks sit in, written down whenever it changes.
 */
public class SlotLayouts internal constructor(
    private val containerSlots: ContainerSlotLog,
    private val commits: CommitQueue,
) {
    private val lastSeenSlots = ConcurrentHashMap<HolderId, Map<Int, Pair<ItemKey, Long>>>()

    /**
     * [holder] keeps its stacks in these [slots] now.
     */
    public fun capture(holder: HolderId, slots: Map<Int, Pair<ItemKey, Long>>) {
        if (lastSeenSlots.put(holder, slots) == slots) return
        val epochMillis = System.currentTimeMillis()
        commits.committing(holder) { containerSlots.record(holder, epochMillis, slots) }
    }
}
