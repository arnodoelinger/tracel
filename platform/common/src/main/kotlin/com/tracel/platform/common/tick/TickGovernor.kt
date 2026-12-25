package com.tracel.platform.common.tick

import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.server.Ticks
import com.tracel.platform.common.util.runtime.Tried
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume

public const val CLOCK_EVERY: Int = 8
public const val NBT_WEIGHT: Int = 4
public const val ENTITY_WEIGHT: Int = CLOCK_EVERY

/**
 * Parks a rollback until the region's next tick. What a tick may hold of the thread
 * is [TickBudget]'s to say, and it is the same for everything `Tracel` does there.
 */
public class TickGovernor(private val game: Ticks, public val settings: GovernorSettings = GovernorSettings()) {
    init {
        TickBudgets.settings = settings
    }

    /**
     * Runs [work] on the region that owns the chunk at [chunkX], [chunkZ],
     * timed against the thread's budget. When the tick has none left it comes back
     * a tick later, and so on until it does. [work] answers whether it is done;
     * if not, it is asked again next tick, so a look that cannot be cut short can
     * still be cut up.
     */
    @JvmExposeBoxed
    public fun whenRoom(world: WorldId, chunkX: Int, chunkZ: Int, work: () -> Boolean) {
        fun attempt() {
            val budget = TickBudgets.here()
            if (budget != null && budget.exhausted()) {
                budget.deferredOne()
                runCatching { game.later(world, chunkX, chunkZ, work = ::attempt) }.onFailure { val _ = work() }
            } else {
                val done = budget?.tryRun { work() } ?: work()
                if (!done) runCatching { game.later(world, chunkX, chunkZ, work = ::attempt) }.orLog(Tried.SCHEDULE)
            }
        }
        game.execute(world, chunkX, chunkZ, ::attempt)
    }

    /**
     * Resumes on the region that owns the chunk, one tick from now.
     *
     * `false` when nothing will ever tick it.
     */
    internal suspend fun nextTick(world: WorldId, chunkX: Int, chunkZ: Int): Boolean =
        suspendCancellableCoroutine { continuation ->
            val callOff = runCatching {
                game.later(world, chunkX, chunkZ) { continuation.resume(true) }
            }.getOrElse {
                // Shutting down: nothing will ever tick this, so carry on and let cancellation land
                continuation.resume(false)
                return@suspendCancellableCoroutine
            }
            continuation.invokeOnCancellation { callOff() }
        }
}

/**
 * Runs [work] on the region thread already holding the chunk at [chunkX], [chunkZ],
 * once the tick has budget left to start it: the work calls [Throttle.yieldIfSpent]
 * where it can stop. [guard] is the self-write flag the work needs raised, if any.
 */
public suspend fun <T> TickGovernor.throttled(
    world: WorldId,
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
 * One restore's turns on a tick thread.
 */
public class Throttle(
    private val governor: TickGovernor,
    private val guard: SelfManagedWorldGuard,
    private val world: WorldId,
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
    public suspend fun admit() {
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
    public fun enter() {
        previous = guard.enter()
        budget = TickBudgets.here()?.also(TickBudget::begin)
        inTurn = true
    }

    /**
     * Closes a turn and restores the self-write flag.
     */
    public fun leave() {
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
    public fun spent(weight: Int = 1): Boolean {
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
    public fun remainingNanos(): Long = (budget?.remainingNanos() ?: MIN_SLICE_NANOS).coerceAtLeast(MIN_SLICE_NANOS)

    /**
     * Hands the tick back when the budget is gone; [afterHop] drops
     * whatever the gap made stale.
     */
    public suspend inline fun yieldIfSpent(afterHop: () -> Unit = {}): Unit = yieldIfSpent(1, afterHop)

    /**
     * [yieldIfSpent] for a step worth [weight] plain ones.
     */
    public suspend inline fun yieldIfSpent(weight: Int, afterHop: () -> Unit = {}) {
        if (!spent(weight)) return
        nextTick()
        afterHop()
    }

    /**
     * Runs [work] as a unit of its own on the region [region] names, whose chunk
     * is [otherX], [otherZ], while this turn is parked: that thread has a budget
     * of its own, and this one is not spending it meanwhile.
     */
    public suspend fun <T> elsewhere(region: CoroutineContext, otherX: Int, otherZ: Int, work: suspend () -> T): T {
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
    public suspend fun nextTick() {
        do {
            leave()
            val scheduled = governor.nextTick(world, chunkX, chunkZ)
            enter()
            if (budget?.exhausted() == true) budget?.deferredOne()
        } while (scheduled && budget?.exhausted() == true)
    }
}
