package com.tracel.platform.fabric.server

import com.tracel.engine.common.io.failed
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.server.Ticks
import com.tracel.platform.common.tick.TickBudgets
import net.minecraft.server.MinecraftServer
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList

private const val NANOS_PER_MILLI = 1_000_000.0

/**
 * [Ticks] of the one thread the game has here.
 */
internal class FabricTicks(private val server: MinecraftServer) : Ticks {
    private val waiting = ConcurrentLinkedQueue<Waiting>()
    private val every = CopyOnWriteArrayList<() -> Unit>()
    override val onTickThread: Boolean get() = server.isSameThread

    private class Waiting(val work: () -> Unit) {
        @Volatile
        var off = false
    }
    override val current: Int get() = server.tickCount

    override fun execute(world: WorldId, chunkX: Int, chunkZ: Int, work: () -> Unit) = server.execute(work)

    override fun later(world: WorldId, chunkX: Int, chunkZ: Int, work: () -> Unit): () -> Unit {
        check(server.isRunning) { "The server is stopping." }
        val one = Waiting(work)
        val _ = waiting.add(one)
        return { one.off = true }
    }

    override fun every(work: () -> Unit) {
        val _ = every.add(work)
    }

    private fun tick() {
        every.forEach(::attempt)
        // What it adds now is for the next tick
        repeat(waiting.size) {
            val one = waiting.poll() ?: return
            if (!one.off) attempt(one.work)
        }
    }

    private fun attempt(work: () -> Unit) = try {
        work()
    } catch (failure: Throwable) {
        LOG.failed("Work for this tick failed", failure)
    }

    companion {
        @Volatile
        private var live: FabricTicks? = null

        fun listen(ticks: FabricTicks?) {
            live = ticks
        }

        fun started() {
            val ticks = live ?: return
            TickBudgets.tickStarted(ticks.current)
            ticks.tick()
        }

        fun ended(nanos: Long) {
            if (live != null) TickBudgets.tickEnded(nanos / NANOS_PER_MILLI)
        }
    }
}
