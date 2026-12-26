package com.tracel.platform.paper.listener.support

import org.bukkit.World
import org.bukkit.event.Event
import org.bukkit.event.block.BlockEvent
import org.bukkit.event.entity.EntityEvent
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.hanging.HangingEvent
import org.bukkit.event.inventory.InventoryEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.player.PlayerEvent
import org.bukkit.event.vehicle.VehicleEvent
import org.bukkit.event.weather.WeatherEvent
import org.bukkit.event.world.GenericGameEvent
import org.bukkit.event.world.WorldEvent

/**
 * The world this happened in, or `null` for one that has none.
 */
internal fun Event.world(): World? = when (this) {
    is BlockEvent -> block.world
    is PlayerEvent -> player.world
    is EntityEvent -> entity.world
    is InventoryEvent -> view.player.world
    is InventoryMoveItemEvent -> initiator.location?.world
    is InventoryPickupItemEvent -> item.world
    is HangingEvent -> entity.world
    is VehicleEvent -> vehicle.world
    is PlayerLeashEntityEvent -> player.world
    is WorldEvent -> world
    is WeatherEvent -> world
    is GenericGameEvent -> location.world
    else -> null
}
