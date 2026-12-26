package com.tracel.platform.common.tick

import com.tracel.platform.common.server.Ticks
import java.lang.management.ManagementFactory
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.LongAdder

internal const val RECOVER_NANOS: Long = 4_000_000L
internal const val BLAME_NANOS: Long = 10_000_000L
internal const val MAX_DEBT_NANOS: Long = 200_000_000L
internal const val TICK_NANOS: Long = 50_000_000L
internal const val LAG_TOLERANCE_NANOS: Long = 55_000_000L
internal const val MIN_WINDOW_NANOS: Long = 45_000_000L
internal const val MAX_WINDOW_NANOS: Long = 100_000_000L
internal const val IDLE_NANOS: Long = 500_000_000L
internal const val NANOS_PER_MILLI: Double = 1_000_000.0
internal const val MIN_SLICE_NANOS: Long = 200_000L

/**
 * What a rollback may spend on a tick thread: never less than [minNanos], so it
 * always makes progress, never more than [maxNanos]. Both stay between 1 ms and a whole tick.
 */
public data class GovernorSettings(
    val minNanos: Long = 10_000_000L,
    val maxNanos: Long = 40_000_000L,
) {
    internal val ceiling: Long get() = maxNanos.coerceIn(1_000_000L, TICK_NANOS)
    internal val floor: Long get() = minNanos.coerceIn(1_000_000L, ceiling)
}

/**
 * What [TickLedger] counted, or the difference between two readings of it.
 */
public data class BudgetReport(
    val ticks: Long,
    val busyTicks: Long,
    val usedNanos: Long,
    val forcedNanos: Long,
    val overCeiling: Long,
    val overshotNanos: Long,
    val deferred: Long,
    val laggedTicks: Long,
    val gcMillisInLagged: Long,
    val peakNanos: Long,
    val peakOvershootNanos: Long,
    val starvedTicks: Long,
) {
    /**
     * What happened since [before]. Peaks are not differences: they are
     * the peak since the server started, so a window that did not beat
     * it shows it anyway.
     */
    public operator fun minus(before: BudgetReport): BudgetReport = BudgetReport(
        ticks - before.ticks, busyTicks - before.busyTicks, usedNanos - before.usedNanos,
        forcedNanos - before.forcedNanos, overCeiling - before.overCeiling, overshotNanos - before.overshotNanos,
        deferred - before.deferred, laggedTicks - before.laggedTicks, gcMillisInLagged - before.gcMillisInLagged,
        peakNanos, peakOvershootNanos, starvedTicks - before.starvedTicks,
    )
}

/**
 * Everything `Tracel` took of tick threads, counted.
 *
 * Any thread.
 */
public class TickLedger {
    private val ticks = LongAdder()
    private val busy = LongAdder()
    private val used = LongAdder()
    private val forced = LongAdder()
    private val over = LongAdder()
    private val overshot = LongAdder()
    private val deferred = LongAdder()
    private val lagged = LongAdder()
    private val gcInLagged = LongAdder()
    private val peak = AtomicLong()
    private val peakOvershoot = AtomicLong()
    private val starved = LongAdder()

    /**
     * One tick closed on one thread.
     */
    public fun tick(
        usedNanos: Long, forcedNanos: Long, overshootNanos: Long, ceiling: Long, allowedNanos: Long, lagged: Boolean,
        gcMillis: Long,
    ) {
        ticks.increment()
        if (lagged) {
            this.lagged.increment()
            gcInLagged.add(gcMillis)
        }
        if (usedNanos <= 0L) return
        busy.increment()
        if (allowedNanos * 2 < ceiling) starved.increment()
        used.add(usedNanos)
        forced.add(forcedNanos)
        if (usedNanos > ceiling) over.increment()
        if (overshootNanos > 0L) {
            overshot.add(overshootNanos)
            peakOvershoot.accumulateAndGet(overshootNanos, ::maxOf)
        }
        peak.accumulateAndGet(usedNanos, ::maxOf)
    }

    /**
     * A unit of work that found the budget spent and went to the next tick.
     */
    public fun deferred(): Unit = deferred.increment()

    /**
     * What the counters say now.
     */
    public fun read(): BudgetReport = BudgetReport(
        ticks = ticks.sum(),
        busyTicks = busy.sum(),
        usedNanos = used.sum(),
        forcedNanos = forced.sum(),
        overCeiling = over.sum(),
        overshotNanos = overshot.sum(),
        deferred = deferred.sum(),
        laggedTicks = lagged.sum(),
        gcMillisInLagged = gcInLagged.sum(),
        peakNanos = peak.get(),
        peakOvershootNanos = peakOvershoot.get(),
        starvedTicks = starved.sum(),
    )
}

/**
 * What `Tracel` may still take of the tick this thread is in.
 *
 * One per tick thread (the main thread, or on `Folia` a region's) and shared by
 * everything `Tracel` does there: turns of [Throttle]s, looks, and the capture handlers.
 * Work that can wait asks first and moves to the next tick when the answer is no; work that
 * cannot wait ([forced]) is charged and never refused. Thread-confined.
 *
 * A unit that cannot be cut overshoots now and pays for it later: the overshoot is subtracted
 * from the next tick. How much a tick may take comes from how long the last one really was,
 * collector pauses taken out: halved after one that ran over 50 ms with `Tracel` busy in it but
 * within budget, up by 4 ms after any other, between the floor and the ceiling of [settings].
 */
public class TickBudget(
    private val settings: () -> GovernorSettings = { GovernorSettings() },
    private val ledger: TickLedger = TickLedger(),
    private val clock: () -> Long = System::nanoTime,
    private val gcMillis: () -> Long = { 0L },
) {
    private var tick = Int.MIN_VALUE
    private var rolledAt = 0L
    private var level = settings().ceiling
    private var allowed = level
    private var debt = 0L
    private var used = 0L
    private var forcedNanos = 0L
    private var open = 0
    private var openedAt = 0L
    private var gcAtRoll = 0L
    private var lastLagged = false

    public val allowedNanos: Long get() = allowed
    public val debtNanos: Long get() = debt
    public val levelNanos: Long get() = level
    public val currentTick: Int get() = tick

    /**
     * Nanoseconds taken this tick, including a turn still running.
     */
    public fun usedNanos(): Long = used + if (open > 0) clock() - openedAt else 0L

    /**
     * Nanoseconds left this tick; negative once it is overspent.
     */
    public fun remainingNanos(): Long = allowed - usedNanos()

    /**
     * Whether nothing new may start this tick.
     */
    public fun exhausted(): Boolean = remainingNanos() <= 0L

    /**
     * A turn of work starts running on this thread.
     * Turns nest; only the outermost is timed.
     */
    public fun begin() {
        if (open++ == 0) openedAt = clock()
    }

    /**
     * The turn that [begin] opened stops running on this thread.
     */
    public fun end() {
        if (open == 0) return
        if (--open == 0) used += clock() - openedAt
    }

    /**
     * Takes [nanos] that nobody could have been asked about.
     */
    public fun charge(nanos: Long) {
        if (nanos <= 0L) return
        used += nanos
        forcedNanos += nanos
    }

    /**
     * Runs [block], which cannot wait: an event handler that must see the world as it is.
     * It is timed and charged, and never refused; inside a running turn it is already
     * being timed.
     */
    public inline fun <T> forced(block: () -> T): T {
        if (running()) return block()
        val from = now()
        try {
            return block()
        } finally {
            charge(now() - from)
        }
    }

    /**
     * Runs [block] if there is budget left, timed and charged;
     * `null` when the tick is spent and [block] did not run.
     */
    public inline fun <T : Any> tryRun(block: () -> T): T? {
        if (exhausted()) {
            deferredOne()
            return null
        }
        begin()
        try {
            return block()
        } finally {
            end()
        }
    }

    /**
     * Whether a turn is running here, whose time is already being counted.
     */
    public fun running(): Boolean = open > 0

    /**
     * The clock this budget reads.
     */
    public fun now(): Long = clock()

    /**
     * Counts a unit of work that moved to the next tick.
     */
    public fun deferredOne(): Unit = ledger.deferred()

    /**
     * A new tick starts. [previousNanos] is how long the one before it really ran,
     * if known; a negative number means it is not, and the regulator holds.
     */
    public fun roll(tickNumber: Int, previousNanos: Long) {
        val now = clock()
        if (open > 0) {
            // A turn parked across the boundary: it was not running for the time it was away
            used += minOf(now - openedAt, TICK_NANOS)
            openedAt = now
        }
        val before = settings()
        val paid = level - allowed
        val unpaid = (debt - paid).coerceAtLeast(0L)
        val gc = gcMillis()
        val paused = (gc - gcAtRoll) * NANOS_PER_MILLI.toLong()
        val overshoot = (used - paused - allowed).coerceAtLeast(0L)
        if (rolledAt != 0L) {
            ledger.tick(used, forcedNanos, overshoot, before.ceiling, allowed, lastLagged, gc - gcAtRoll)
        }
        debt = (unpaid + overshoot).coerceAtMost(MAX_DEBT_NANOS)

        lastLagged = previousNanos - paused > TICK_NANOS
        if (previousNanos >= 0L) {
            val ours = overshoot == 0L && used - paused >= BLAME_NANOS
            if (!lastLagged) level += RECOVER_NANOS else if (ours) level /= 2
        }
        level = level.coerceIn(before.floor, before.ceiling)
        allowed = (level - debt).coerceAtLeast(before.floor)

        used = 0L
        forcedNanos = 0L
        tick = tickNumber
        rolledAt = now
        gcAtRoll = gc
        if (open > 0) openedAt = now
    }

    /**
     * Where no tick event exists (`Folia` has none per region).
     */
    public fun sync(counter: Int?) {
        val now = clock()
        if (rolledAt != 0L) {
            val gap = now - rolledAt
            if (gap < MIN_WINDOW_NANOS) return
            if (counter != null && counter == tick && gap < MAX_WINDOW_NANOS) return
        }
        val gap = now - rolledAt
        val passed = if (counter != null && tick != Int.MIN_VALUE) (counter - tick).coerceAtLeast(1) else 1
        val unreadable = counter == null && gap >= 2 * MAX_WINDOW_NANOS
        val period = if (rolledAt == 0L || gap >= IDLE_NANOS || unreadable) -1L else gap / passed
        roll(counter ?: 0, if (period < 0L) period else if (period > LAG_TOLERANCE_NANOS) period else 0L)
    }
}

/**
 * Where the budgets of this server live: one per tick thread.
 */
public object TickBudgets {
    private val collectors = runCatching { ManagementFactory.getGarbageCollectorMXBeans() }.getOrDefault(emptyList())
        .filterNot { "Concurrent" in it.name || "Cycles" in it.name }

    private val here = ThreadLocal.withInitial {
        if (onTickThread()) TickBudget(settings = { settings }, ledger = ledger, gcMillis = ::gcMillis) else null
    }

    private val pendingLength = ThreadLocal.withInitial { -1L }

    /**
     * The game that ticks. Set before anything asks for a budget.
     */
    @Volatile
    public var game: Ticks? = null

    @Volatile
    public var settings: GovernorSettings = GovernorSettings()

    public val ledger: TickLedger = TickLedger()

    @Volatile
    public var ticksAnnounced: Boolean = false

    /**
     * The budget of the tick the calling thread is in; `null` off a tick thread,
     * where nothing is metered.
     */
    public fun here(): TickBudget? {
        val budget = here.get() ?: return null
        if (!ticksAnnounced) budget.sync(game?.current)
        return budget
    }

    /**
     * A tick starts on this thread. Not every server says so.
     */
    public fun tickStarted(tick: Int) {
        ticksAnnounced = true
        val budget = here.get() ?: return
        budget.roll(tick, previousNanos = pendingLength.get())
        pendingLength.set(-1L)
    }

    /**
     * The tick ended, after [millis] ms.
     */
    public fun tickEnded(millis: Double) {
        pendingLength.set((millis * NANOS_PER_MILLI).toLong())
    }

    /**
     * [TickBudget.forced] on this thread's budget; unmetered off a tick thread. The generated listeners call it.
     */
    public inline fun <T> forced(block: () -> T): T {
        val budget = here() ?: return block()
        return budget.forced(block)
    }

    private fun onTickThread(): Boolean = game?.onTickThread == true

    private fun gcMillis(): Long = collectors.sumOf { it.collectionTime.coerceAtLeast(0L) }
}
