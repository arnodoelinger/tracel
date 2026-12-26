package com.tracel.platform.paper.bukkit.server

import com.tracel.annotations.Unstable
import com.tracel.platform.common.server.classes.ServerClass
import com.tracel.platform.common.server.classes.ServerField
import com.tracel.platform.common.server.classes.ServerMethod
import org.bukkit.World
import java.lang.reflect.Method
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * The tick scheduled block ticks run by.
 */
@Unstable
internal object BlockClock {
    private val lavaDelays = ConcurrentHashMap<UUID, Int>()

    private const val LAVA_DELAY = 30
    private const val FAST_LAVA_DELAY = 10

    private val folia: Handles? by lazy {
        runCatching {
            Handles(
                handle = ServerClass.CRAFT_WORLD.load().getMethod(ServerMethod.GET_HANDLE.id),
                time = ServerClass.LEVEL.load().getMethod(ServerMethod.GET_REDSTONE_GAME_TIME.id),
            )
        }.getOrNull()
    }

    private val lavaHandles: LavaHandles? by lazy {
        runCatching {
            LavaHandles(
                handle = ServerClass.CRAFT_WORLD.load().getMethod(ServerMethod.GET_HANDLE.id),
                lava = ServerClass.FLUIDS.load().getField(ServerField.LAVA.id).get(null),
                delay = ServerClass.FLUID.load()
                    .getMethod(ServerMethod.GET_TICK_DELAY.id, ServerClass.LEVEL_READER.load()),
            )
        }.getOrNull()
    }

    private class Handles(val handle: Method, val time: Method)

    private class LavaHandles(val handle: Method, val lava: Any, val delay: Method)

    /**
     * Ticks lava in [world] takes to answer a change beside it: the nether's is faster,
     * and `Paper` may set either.
     */
    fun lavaDelay(world: World): Int = lavaDelays.computeIfAbsent(world.uid) {
        val handles = lavaHandles
        val read = handles?.let { runCatching { it.delay.invoke(it.lava, it.handle.invoke(world)) as Int }.getOrNull() }
        read ?: if (world.environment == World.Environment.NETHER) FAST_LAVA_DELAY else LAVA_DELAY
    }

    /**
     * The tick [world] is in, on the thread that owns the place asked about.
     */
    fun now(world: World): Long {
        val folia = folia ?: return world.gameTime
        return folia.time.invoke(folia.handle.invoke(world)) as Long
    }
}
