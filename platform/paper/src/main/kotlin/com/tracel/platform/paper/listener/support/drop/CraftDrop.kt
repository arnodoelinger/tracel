package com.tracel.platform.paper.listener.support.drop

import com.tracel.engine.model.flow.HolderDelta
import com.tracel.platform.paper.util.concurrent.tickMap
import com.tracel.platform.paper.util.concurrent.tickSet
import java.util.*

/**
 * Crafts thrown straight from the result slot (Q, ctrl-Q).
 */
internal object CraftDrop {
    private const val TTL_TICKS = 40L

    private val expecting = tickSet<UUID>(TTL_TICKS, 4_096)
    private val thrown = tickMap<UUID, List<HolderDelta>>(TTL_TICKS, 4_096)

    fun expect(player: UUID) {
        expecting.mark(player)
    }

    fun expecting(player: UUID): Boolean = player in expecting

    fun add(player: UUID, pile: HolderDelta) {
        thrown.put(player, thrown[player].orEmpty() + pile)
    }

    fun take(player: UUID): List<HolderDelta> {
        expecting.remove(player)
        return thrown.remove(player).orEmpty()
    }
}
