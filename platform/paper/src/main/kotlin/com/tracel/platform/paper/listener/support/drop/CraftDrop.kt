package com.tracel.platform.paper.listener.support.drop

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.platform.paper.util.concurrent.tickMap
import com.tracel.platform.paper.util.concurrent.tickSet
import java.util.*

/**
 * Crafts thrown straight from the result slot (Q, ctrl-Q).
 */
internal object CraftDrop {
    data class Thrown(val pile: HolderId.ItemEntity, val itemKey: ItemKey, val quantity: Long)

    private const val TTL_TICKS = 40L

    private val expecting = tickSet<UUID>(TTL_TICKS, 4_096)
    private val thrown = tickMap<UUID, List<Thrown>>(TTL_TICKS, 4_096)

    fun expect(player: UUID) {
        expecting.mark(player)
    }

    fun expecting(player: UUID): Boolean = player in expecting

    fun add(player: UUID, pile: Thrown) {
        thrown.put(player, thrown[player].orEmpty() + pile)
    }

    fun take(player: UUID): List<Thrown> {
        expecting.remove(player)
        return thrown.remove(player).orEmpty()
    }
}
