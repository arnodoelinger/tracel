package com.tracel.platform.fabric.server

import com.tracel.api.fabric.id
import com.tracel.engine.model.world.WorldId
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level

internal val ServerLevel.worldId: WorldId get() = WorldId(id)

/**
 * What people call this world, in commands and in the config.
 *
 * The same names as on `Paper`.
 */
internal val ServerLevel.worldName: String
    get() {
        val main = server.worldData.levelName
        return when (dimension()) {
            Level.OVERWORLD -> main
            Level.NETHER -> "${main}_nether"
            Level.END -> "${main}_the_end"
            else -> dimension().identifier().toString()
        }
    }
