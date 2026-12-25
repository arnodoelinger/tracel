package com.tracel.platform.fabric.capture

import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.Level
import net.minecraft.world.level.block.state.BlockState
import java.util.*

/**
 * Where the mixins report to: who is doing something right now,
 * and what changed meanwhile.
 *
 * Kept per thread, since the game builds chunks on others too.
 */
internal object BlockWatch {
    private val acting = ThreadLocal<UUID?>()

    @Volatile
    var blocks: BlockCapture? = null

    /**
     * From here on it is [player]. Returns who it was, for [end].
     */
    @JvmStatic
    fun begin(player: UUID): UUID? {
        val before = acting.get()
        acting.set(player)
        return before
    }

    /**
     * From here on it is [before] again.
     */
    @JvmStatic
    fun end(before: UUID?) = acting.set(before)

    /**
     * The block [at] was [before] and is [after].
     */
    @JvmStatic
    fun changed(level: Level, at: BlockPos, before: BlockState, after: BlockState) {
        val player = acting.get() ?: return
        if (level !is ServerLevel) return
        blocks?.changed(
            level = level,
            at = at,
            before = before,
            after = after,
            player = player,
        )
    }
}
