package com.tracel.platform.common.capture.blame

import com.tracel.annotations.Unstable
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.tick.tickMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whose signal runs through redstone.
 */
@Unstable
public object SignalCell {
    private val marks = tickMap<BlockPos, Mark>(KEEP_TICKS, 65_536)
    private val fills = tickMap<BlockPos, HolderId>(ANSWER_TICKS, 4_096)
    private val stirred = LongArray(SECTIONS)
    private val asked = AtomicInteger()

    @Volatile
    private var askedAt = 0L

    private const val ANSWER_TICKS = 10L
    private const val KEEP_TICKS = 1_200L
    private const val RELEASE_TICKS = 200L
    private const val LIFE_TICKS = 6_000L
    private const val LAPS = 16
    private const val PER_TICK = 4_096
    private const val REACH = 2
    private const val SECTIONS = 4_096

    private class Press(val by: HolderId, val tick: Long)

    /**
     * A block that changed because of somebody.
     */
    public class Mark private constructor(private val press: Press, internal val tick: Long, private val laps: Int) {
        public val by: HolderId? get() = press.by.takeIf { laps < LAPS && tick - press.tick <= LIFE_TICKS }

        internal constructor(by: HolderId, now: Long) : this(Press(by, now), now, 0)

        internal val held: Boolean get() = tick - press.tick <= RELEASE_TICKS

        internal fun after(own: Mark?, now: Long): Mark = Mark(
            press = press,
            tick = now,
            laps = if (own?.press === press) maxOf(laps, own.laps + 1) else laps,
        )

        /**
         * The later of the two signals, and of equals the one that is somebody's.
         */
        public fun or(other: Mark?): Mark = when {
            other == null || other.tick < tick -> this
            other.tick > tick -> other
            else -> if (by == null) other else this
        }
    }

    /**
     * [by] pulled the lever [at], stepped on the plate there or broke what gave a signal.
     */
    public fun pressed(at: BlockPos, by: HolderId): Unit = mark(at, Mark(by, GameClock.now()))

    /**
     * [by] has just had a hand in the container [at], and a comparator may tell.
     */
    public fun filled(at: BlockPos, by: HolderId) {
        fills.put(at, by)
        stir(at, GameClock.now())
    }

    /**
     * Whether a signal of somebody may be around [x], [y], [z] at all.
     */
    public fun isAwake(x: Int, y: Int, z: Int): Boolean =
        GameClock.now() - stirred[slotOf(x shr 4, y shr 4, z shr 4)] <= ANSWER_TICKS

    /**
     * Whether there is any time left in this tick to follow another change.
     */
    public fun hasTime(): Boolean {
        val now = GameClock.now()
        if (askedAt != now) {
            askedAt = now
            asked.set(0)
        }
        return asked.incrementAndGet() <= PER_TICK
    }

    /**
     * Whether what happened [at] this block in this tick is known already.
     */
    public fun isTold(at: BlockPos): Boolean = marks[at]?.tick == GameClock.now()

    /**
     * The signal that went through [at] a moment ago.
     */
    public fun at(at: BlockPos): Mark? = marks[at]?.takeIf { GameClock.now() - it.tick <= ANSWER_TICKS }

    /**
     * The signal of whoever touched the container [at] a moment ago.
     */
    public fun fillOf(at: BlockPos): Mark? =
        (fills[at] ?: at.around.firstNotNullOfOrNull { fills[it] })?.let { Mark(it, GameClock.now()) }

    /**
     * A signal that starts with [by] now, in a block that is not of redstone.
     */
    public fun startedBy(by: HolderId): Mark = Mark(by, GameClock.now())

    /**
     * The block [at] changed because of the signal [from].
     */
    public fun passed(at: BlockPos, from: Mark): Unit = mark(at, from.after(marks[at], GameClock.now()))

    /**
     * The button or the plate [at] came back up. That is still whoever pressed it.
     */
    public fun released(at: BlockPos) {
        marks[at]?.takeIf { it.held }?.let { passed(at, it) }
    }

    private fun mark(at: BlockPos, mark: Mark) {
        marks.put(at, mark)
        if (mark.by != null) stir(at, mark.tick)
    }

    private fun stir(at: BlockPos, now: Long) {
        (val x, val y, val z) = at
        for (sx in (x - REACH shr 4)..(x + REACH shr 4)) {
            for (sy in (y - REACH shr 4)..(y + REACH shr 4)) {
                for (sz in (z - REACH shr 4)..(z + REACH shr 4)) stirred[slotOf(sx, sy, sz)] = now
            }
        }
    }

    private fun slotOf(x: Int, y: Int, z: Int): Int = (x * 73_856_093 xor y * 19_349_663 xor z * 83_492_791) and SECTIONS - 1
}
