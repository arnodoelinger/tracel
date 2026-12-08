package com.tracel.plugin.bukkit.server

import com.tracel.api.Unstable
import org.bukkit.World
import java.lang.reflect.Method

/**
 * The tick scheduled block ticks run by.
 */
@Unstable
internal object BlockClock {
    private class Handles(val handle: Method, val time: Method)

    private val folia: Handles? by lazy {
        runCatching {
            Handles(
                handle = ServerClass.CRAFT_WORLD.load().getMethod(ServerMethod.GET_HANDLE.id),
                time = ServerClass.LEVEL.load().getMethod(ServerMethod.GET_REDSTONE_GAME_TIME.id),
            )
        }.getOrNull()
    }

    /** The tick [world] is in, on the thread that owns the place asked about. */
    fun now(world: World): Long {
        val folia = folia ?: return world.gameTime
        return folia.time.invoke(folia.handle.invoke(world)) as Long
    }
}
