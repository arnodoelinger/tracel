package com.tracel.platform.paper.listener.world

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent
import com.tracel.annotations.Observes
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.platform.common.capture.EntityKinds
import org.bukkit.entity.EntityType
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.Listener

/**
 * Tells [EntityKinds] who comes and goes.
 */
internal class EntityKindListener(private val kinds: EntityKinds) : Listener {
    @Observes(ignoreCancelled = false)
    fun onAdd(event: EntityAddToWorldEvent) {
        val entity = event.entity
        if (entity is Player || entity is Item) return
        kinds.appeared(entity.uniqueId, entity.type.kind())
    }

    @Observes(ignoreCancelled = false)
    fun onRemove(event: EntityRemoveFromWorldEvent) = kinds.left(event.entity.uniqueId)
}

/**
 * What kind of mob this is, as the log keeps it: `minecraft:zombie`.
 */
internal fun EntityType.kind(): EntityTypeKey = EntityTypeKey(key().asString())
