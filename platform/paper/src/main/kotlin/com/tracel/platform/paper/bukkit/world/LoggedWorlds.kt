package com.tracel.platform.paper.bukkit.world

import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.config.LoggingSettings
import org.bukkit.Bukkit
import org.bukkit.World

/**
 * What is logged in [world].
 */
internal fun LoggingSettings.at(world: World): LoggingSettings = if (worlds.isEmpty()) this else at(world.name)

/**
 * What is logged in [world], if it exists.
 */
internal fun LoggingSettings.at(world: WorldId): LoggingSettings =
    if (worlds.isEmpty()) this else at(Bukkit.getWorld(world.uuid)?.name)
