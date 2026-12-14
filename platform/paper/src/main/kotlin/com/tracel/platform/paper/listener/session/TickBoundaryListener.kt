package com.tracel.platform.paper.listener.session

import com.destroystokyo.paper.event.server.ServerTickEndEvent
import com.destroystokyo.paper.event.server.ServerTickStartEvent
import com.tracel.annotations.Observes
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.paper.services.monitoring.TickBudgets

/**
 * Tells the tick budget where the main thread's ticks start and how long they really ran.
 *
 * `Paper` only, because `Folia` fires neither, and the budget finds its own
 * boundaries there.
 */
class TickBoundaryListener(services: TracelServices) : TracelListener(services) {
    @Observes(ignoreCancelled = false)
    fun onTickStart(event: ServerTickStartEvent) = TickBudgets.tickStarted(event.tickNumber)

    @Observes(ignoreCancelled = false)
    fun onTickEnd(event: ServerTickEndEvent) = TickBudgets.tickEnded(event.tickDuration)
}
