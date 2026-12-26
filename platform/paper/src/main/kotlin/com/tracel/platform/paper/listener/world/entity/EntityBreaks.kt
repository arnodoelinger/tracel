package com.tracel.platform.paper.listener.world.entity

import com.tracel.platform.common.capture.RemovalKind
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.tick.TickBudgets
import com.tracel.platform.game.blame.breaker
import com.tracel.platform.game.capture.EntityCapture
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.server.handle
import org.bukkit.Bukkit
import org.bukkit.entity.Entity
import org.bukkit.entity.Hanging
import org.bukkit.event.Event
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.entity.EntityEvent
import org.bukkit.plugin.Plugin

private const val EVENTS = "io.papermc.paper.event.entity"

/**
 * What stands on a block and breaks at one blow, a cushion. Frames and paintings
 * have an event of their own.
 *
 * This event is newer than the API `Tracel` is built on, so it goes by its name.
 */
internal class EntityBreaks(
    private val capture: EventCapture,
    private val entities: EntityCapture,
    private val hulls: HullCapture,
    private val triggers: RedstoneTrigger,
) : Listener {
    /**
     * Does nothing on a server that has no such event.
     */
    fun register(plugin: Plugin, wants: (Event) -> Boolean) {
        val broken = eventOf("EntityBreakEvent") ?: return
        val remover = eventOf("EntityBreakByEntityEvent")?.getMethod("getRemover") ?: return
        val cause = broken.getMethod("getCause")
        Bukkit.getPluginManager().registerEvent(
            broken,
            this,
            EventPriority.MONITOR,
            { _, event ->
                if (event is EntityEvent && event.entity !is Hanging && wants(event)) TickBudgets.forced {
                    onBreak(
                        entity = event.entity,
                        by = if (remover.declaringClass.isInstance(event)) remover.invoke(event) as Entity? else null,
                        blast = cause.invoke(event).toString() == "EXPLOSION",
                    )
                }
            },
            plugin,
            true,
        )
    }

    private fun onBreak(entity: Entity, by: Entity?, blast: Boolean) {
        val going = entity.handle
        val hull = capture.hull(entity)
        val blame = triggers.breaker(going, by?.handle, blast)
        if (blame != null) entities.doomed(going, blame)
        entities.gone(going, RemovalKind.RECORD)
        hulls.destroyed(hull, blame?.who ?: hulls.blastedOrDispensed(hull))
    }

    private fun eventOf(name: String): Class<out Event>? =
        runCatching { Class.forName("$EVENTS.$name").asSubclass(Event::class.java) }.getOrNull()
}
