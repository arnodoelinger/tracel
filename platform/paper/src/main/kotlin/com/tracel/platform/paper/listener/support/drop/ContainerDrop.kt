package com.tracel.platform.paper.listener.support.drop

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.platform.paper.util.concurrent.tickMap
import java.util.*

/**
 * Temporary storage for items dropped directly from container slots.
 */
internal object ContainerDrop {
    data class Pending(val from: HolderId, val itemKey: ItemKey)

    private const val TTL_TICKS = 20L

    private val byPlayer = tickMap<UUID, Pending>(TTL_TICKS, 4_096)

    fun expect(player: UUID, from: HolderId, itemKey: ItemKey) {
        byPlayer.put(player, Pending(from, itemKey))
    }

    fun take(player: UUID, itemKey: ItemKey): HolderId? {
        val pending = byPlayer[player] ?: return null
        if (pending.itemKey != itemKey) return null
        byPlayer.remove(player)
        return pending.from
    }
}
