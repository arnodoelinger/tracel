package com.tracel.platform.paper.listener

import com.tracel.annotations.Observes
import com.tracel.platform.paper.capture.MaterialCapture
import com.tracel.platform.paper.capture.ShapeCapture
import com.tracel.platform.paper.services.TracelServices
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
    internal val services: TracelServices,
) : Listener {
    protected val shape: ShapeCapture get() = services.capturing.shape

    protected val material: MaterialCapture get() = services.capturing.material

    protected val restoring: Boolean get() = services.listeners.selfManagedWorld.isRestoring

    /**
     * Schedules [work] on the region that owns [at] and makes flush wait for it.
     */
    protected fun later(at: Location, ticks: Long = 1L, work: () -> Unit) = services.capturing.later(at, ticks, work = work)

    /**
     * Entity scheduler.
     *
     * `Folia` will not let another thread read that entity.
     */
    protected fun later(entity: Entity, ticks: Long = 1L, work: () -> Unit) =
        services.capturing.later(entity, ticks, work = work)

    /**
     * Owing mechanism. Storage-thread work a flush must wait for.
     */
    protected fun owing(work: suspend () -> Unit) {
        services.capturing.pendingCaptures.launch(services.scope) { work() }
    }
}
