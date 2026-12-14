package com.tracel.platform.paper.command.action.support

import com.tracel.api.history.HistoryCursor
import com.tracel.platform.paper.command.presenter.line.Stackable

/**
 * Stacks the lines it is given, keeps nothing of them, and leaves a [Checkpoint]
 * every [every] stacks: a walk that starts there makes the same stacks from then on.
 */
internal class CheckpointTrail(each: Boolean, private val every: Long) {
    private class Snap(val at: Long, val cursors: List<HistoryCursor?>, val ghosts: StackGhosts)

    private val snaps = ArrayDeque<Snap>()
    private var pos = 0L
    private var frontier = Long.MAX_VALUE
    private var spacing = 1L

    private val stacker = LookupStacker<Unit>(
        each = each,
        make = {},
        absorb = { _, _ -> },
        emit = {},
        every = every,
        onEvery = ::mark,
    )

    @Volatile
    var points: List<Checkpoint> = emptyList(); private set

    val handed: Long get() = stacker.handed

    /**
     * A batch is about to be read from [cursors] on.
     */
    fun begin(cursors: List<HistoryCursor?>) {
        snaps += Snap(pos, cursors, stacker.snapshot(frontier))
    }

    /**
     * Takes the next line, newest first; nothing of [line] is kept.
     */
    fun add(line: Stackable) {
        stacker.add(line, pos++)
    }

    /**
     * The batch is in, and no line to come is newer than [at];
     * with `null`, none comes.
     */
    fun settle(at: Long?) {
        if (at == null) {
            stacker.finish()
            return
        }
        frontier = at
        stacker.settle(at)
    }

    private fun mark(emitted: Long, firstPending: Long) {
        val from = snaps.indexOfLast { it.at <= firstPending }
        if (from < 0) return
        repeat(from) { snaps.removeFirst() }
        if ((emitted / every) % spacing != 0L) return
        val snap = snaps.first()
        points += Checkpoint(emitted, snap.cursors, snap.ghosts)
        if (points.size > MAX_POINTS) {
            points = points.filterIndexed { n, _ -> n % 2 == 1 }
            spacing *= 2
        }
        // A stack that stays open for ever must not make this a log of the walk
        while (snaps.size > MAX_SNAPS) snaps.removeAt(1)
    }

    companion {
        private const val MAX_POINTS = 512
        private const val MAX_SNAPS = 64
    }
}
