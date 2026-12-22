package com.tracel.platform.paper.services.monitoring

import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.listener.support.guard.SelfManagedWorldGuard
import com.tracel.platform.paper.util.runtime.Tried
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.plugin.Plugin
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

internal const val CLOCK_EVERY = 8
internal const val NBT_WEIGHT = 4
internal const val ENTITY_WEIGHT = CLOCK_EVERY

/**
 * One restore's turns on a tick thread.
 */
internal class Throttle(
    private val governor: TickGovernor,
    private val guard: SelfManagedWorldGuard,
    private val world: World,
    private val chunkX: Int,
    private val chunkZ: Int,
) {
    private var budget: TickBudget? = null
    private var previous = false
    private var inTurn = false
    private var asked = 0

    /**
     * Waits, a tick at a time, until this tick has budget to start with.
     */
    suspend fun admit() {
        while (true) {
            val here = TickBudgets.here()
            if (here == null || !here.exhausted()) return
            here.deferredOne()
            if (!governor.nextTick(world, chunkX, chunkZ)) return
        }
    }

    /**
     * Opens a turn and raises the self-write flag.
     */
    fun enter() {
        previous = guard.enter()
        budget = TickBudgets.here()?.also(TickBudget::begin)
        inTurn = true
    }

    /**
     * Closes a turn and restores the self-write flag.
     */
    fun leave() {
        if (!inTurn) return
        budget?.end()
        budget = null
        guard.leave(previous)
        inTurn = false
    }

    /**
     * Whether the tick's budget is gone. Called between every step, so the clock is read only
     * every few calls; a step that costs more than one says so with [weight].
     */
    fun spent(weight: Int = 1): Boolean {
        asked += weight
        if (asked < CLOCK_EVERY) return false
        asked = 0
        return budget?.exhausted() == true
    }

    /**
     * What is left of this tick's budget, for work that sizes its own slice.
     *
     * Never less than [MIN_SLICE_NANOS].
     */
    fun remainingNanos(): Long = (budget?.remainingNanos() ?: MIN_SLICE_NANOS).coerceAtLeast(MIN_SLICE_NANOS)

    /**
     * Hands the tick back when the budget is gone; [afterHop] drops
     * whatever the gap made stale.
     */
    suspend inline fun yieldIfSpent(afterHop: () -> Unit = {}) = yieldIfSpent(1, afterHop)

    /**
     * [yieldIfSpent] for a step worth [weight] plain ones.
     */
    suspend inline fun yieldIfSpent(weight: Int, afterHop: () -> Unit = {}) {
        if (!spent(weight)) return
        nextTick()
        afterHop()
    }

    /**
     * Runs [work] as a unit of its own on the region [region] names, whose chunk
     * is [otherX], [otherZ], while this turn is parked: that thread has a budget
     * of its own, and this one is not spending it meanwhile.
     */
    suspend fun <T> elsewhere(region: CoroutineContext, otherX: Int, otherZ: Int, work: suspend () -> T): T {
        leave()
        try {
            return withContext(region) { governor.throttled(world, otherX, otherZ) { work() } }
        } finally {
            enter()
        }
    }

    /**
     * Hands the tick back and resumes on the region thread in
     * the first tick that has budget left.
     */
    suspend fun nextTick() {
        do {
            leave()
            val scheduled = governor.nextTick(world, chunkX, chunkZ)
            enter()
            if (budget?.exhausted() == true) budget?.deferredOne()
        } while (scheduled && budget?.exhausted() == true)
    }
}

/**
 * Runs [work] on the region thread already holding the chunk at [chunkX], [chunkZ],
 * once the tick has budget left to start it: the work calls [Throttle.yieldIfSpent]
 * where it can stop. [guard] is the self-write flag the work needs raised, if any.
 */
internal suspend fun <T> TickGovernor.throttled(
    world: World,
    chunkX: Int,
    chunkZ: Int,
    guard: SelfManagedWorldGuard = SelfManagedWorldGuard(),
    work: suspend (Throttle) -> T,
): T {
    val throttle = Throttle(this, guard, world, chunkX, chunkZ)
    throttle.admit()
    throttle.enter()
    try {
        return work(throttle)
    } finally {
        throttle.leave()
    }
}

/**
 * Parks a rollback until the region's next tick. What a tick may hold of the thread
 * is [TickBudget]'s to say, and it is the same for everything `Tracel` does there.
 */
class TickGovernor(private val plugin: Plugin, val settings: GovernorSettings = GovernorSettings()) {
    init {
        TickBudgets.settings = settings
    }

    /**
     * Resumes on the region that owns the chunk, one tick from now.
     *
     * `false` when nothing will ever tick it.
     */
    internal suspend fun nextTick(world: World, chunkX: Int, chunkZ: Int): Boolean =
        suspendCancellableCoroutine { continuation ->
            val task = runCatching {
                Bukkit.getRegionScheduler().runDelayed(plugin, world, chunkX, chunkZ, { continuation.resume(true) }, 1L)
            }.getOrElse {
                // Plugin shutting down: nothing will ever tick this, so carry on and let cancellation land
                continuation.resume(false)
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation { task.cancel() }
        }

    /**
     * Runs [work] on the region that owns the chunk at [chunkX], [chunkZ],
     * timed against the thread's budget. When the tick has none left it comes back
     * a tick later, and so on until it does. [work] answers whether it is done;
     * if not, it is asked again next tick, so a look that cannot be cut short can
     * still be cut up.
     */
    internal fun whenRoom(world: World, chunkX: Int, chunkZ: Int, work: () -> Boolean) {
        val region = Bukkit.getRegionScheduler()
        fun attempt() {
            val budget = TickBudgets.here()
            if (budget != null && budget.exhausted()) {
                budget.deferredOne()
                runCatching { region.runDelayed(plugin, world, chunkX, chunkZ, { attempt() }, 1L) }.onFailure { val _ = work() }
            } else {
                val done = budget?.tryRun { work() } ?: work()
                if (!done) runCatching { region.runDelayed(plugin, world, chunkX, chunkZ, { attempt() }, 1L) }.orLog(Tried.SCHEDULE)
            }
        }
        region.execute(plugin, world, chunkX, chunkZ) { attempt() }
    }
}
