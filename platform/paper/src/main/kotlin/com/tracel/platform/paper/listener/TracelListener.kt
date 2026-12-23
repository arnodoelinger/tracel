package com.tracel.platform.paper.listener

import com.tracel.annotations.Observes
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.MaterialCapture
import com.tracel.platform.paper.capture.ShapeCapture
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.event.Listener

/**
 * Tracel listener abstract.
 *
 * - [shape] is world (blocks / entities, never items)
 * - [material] is lots between holders
 *
 * Delayed work must be [later] / [owing].
 *
 * @see Observes
 */
abstract class TracelListener(
    private val capture: EventCapture,
) : Listener {
    protected val shape: ShapeCapture get() = capture.shape

    protected val material: MaterialCapture get() = capture.material

    protected val restoring: Boolean get() = capture.restoring

    /**
     * Schedules [work] on the region that owns [at] and makes flush wait for it.
     */
    protected fun later(at: Location, ticks: Long = 1L, work: () -> Unit) = capture.later(at, ticks, work)

    /**
     * Entity scheduler.
     *
     * `Folia` will not let another thread read that entity.
     */
    protected fun later(entity: Entity, ticks: Long = 1L, work: () -> Unit) = capture.later(entity, ticks, work)

    /**
     * Owing mechanism. Storage-thread work a flush must wait for.
     */
    protected fun owing(work: suspend () -> Unit) = capture.owing(work)
}
