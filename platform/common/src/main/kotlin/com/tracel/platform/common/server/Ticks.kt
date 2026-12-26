package com.tracel.platform.common.server

import com.tracel.engine.model.world.WorldId

/**
 * The ticks of the game, and the threads they run on.
 *
 * What a chunk needs runs on the thread that owns it; where the game has one thread, that is always the same.
 */
public interface Ticks {
    /**
     * Whether the calling thread is one the game ticks on.
     */
    public val onTickThread: Boolean

    /**
     * Whether the calling thread is the one that owns the chunk.
     */
    public fun owns(world: WorldId, chunkX: Int, chunkZ: Int): Boolean

    /**
     * The number of the tick this thread is in, or `null` if there is none.
     */
    public val current: Int?

    /**
     * Runs [work] on the thread that owns the chunk.
     */
    public fun execute(world: WorldId, chunkX: Int, chunkZ: Int, work: () -> Unit)

    /**
     * Runs [work] there so many [ticks] from now. The answer calls it off.
     *
     * Throws when nothing will ever tick again.
     */
    public fun later(world: WorldId, chunkX: Int, chunkZ: Int, ticks: Long = 1L, work: () -> Unit): () -> Unit

    /**
     * Runs [work] once every tick of the game.
     */
    public fun every(work: () -> Unit)
}
