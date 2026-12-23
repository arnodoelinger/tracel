package com.tracel.platform.paper.capture

import com.tracel.platform.paper.listener.support.guard.SelfManagedWorldGuard
import org.bukkit.Location
import org.bukkit.entity.Entity

/**
 * What a listener hands its findings to.
 *
 * - [shape] is world (blocks / entities, never items)
 * - [material] is lots between holders
 */
class EventCapture(
    val shape: ShapeCapture,
    val material: MaterialCapture,
    private val pending: PendingCaptures,
    private val selfManagedWorld: SelfManagedWorldGuard,
) {
    val restoring: Boolean get() = selfManagedWorld.isRestoring

    /**
     * Schedules [work] on the region that owns [at] and makes flush wait for it.
     */
    fun later(at: Location, ticks: Long = 1L, work: () -> Unit) = pending.later(at, ticks, work)

    /**
     * Schedules [work] on the scheduler of [entity] and makes flush wait for it.
     */
    fun later(entity: Entity, ticks: Long = 1L, work: () -> Unit) = pending.later(entity, ticks, work = work)

    /**
     * Storage-thread [work] a flush must wait for.
     */
    fun owing(work: suspend () -> Unit) {
        pending.launch { work() }
    }
}
