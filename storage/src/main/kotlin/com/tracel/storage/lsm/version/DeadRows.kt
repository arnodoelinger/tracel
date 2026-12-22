package com.tracel.storage.lsm.version

import com.tracel.storage.ffm.SegmentCompare
import com.tracel.storage.lsm.iter.less
import com.tracel.storage.lsm.table.SegmentFileReader
import com.tracel.storage.lsm.table.SegmentRun
import java.util.*

private const val WORTH_IT = 0.125

internal const val CLEARED = 1

/**
 * A segment and the rows of it, by position, that nobody can read any more.
 */
internal class DeadRows(val segment: SegmentFileReader) {
    val rows: BitSet = BitSet()
    private var at = -1
    private var bytes = 0L
    private var deadBytes = 0L

    fun pass(size: Long) {
        at++
        bytes += size
    }

    fun bury(size: Long) {
        rows.set(at)
        deadBytes += size
    }

    fun worthIt(): Boolean = deadBytes > 0 && deadBytes >= bytes * WORTH_IT
}

/**
 * The categories whose latest closed window has not been cleared yet.
 */
internal fun uncleared(version: VersionSnapshot, openWindow: Long): List<Int> =
    version.segments.filter { it.meta.isHistory && it.meta.window < openWindow }
        .groupBy { it.meta.category }
        .filterValues { closed -> closed.maxBy { it.meta.window }.meta.level != CLEARED }
        .keys.sorted()

/**
 * Finds the dead rows of a category in one pass over [segments], all of its windows.
 *
 * A row is dead when a newer version of its key is on disk, whichever window that landed in.
 * A deletion is dead once there is nothing older left for it to hide, so it outlives the rows
 * it kills by one pass.
 *
 * Comes back with nothing when [stopped] says so halfway.
 */
internal fun findDead(segments: List<SegmentFileReader>, horizon: Long, stopped: () -> Boolean): List<DeadRows> {
    val sources = segments.map { Source(DeadRows(it), SegmentRun(it)) }
    val queue = PriorityQueue<Source>(maxOf(1, sources.size)) { a, b -> if (less(a.run, b.run)) -1 else 1 }
    for (source in sources) {
        source.run.seek(ByteArray(0))
        if (source.run.valid) queue += source
    }

    var key = ByteArray(0)
    var started = false
    var settled = false
    var deletion: Source? = null
    var deletionSize = 0L
    while (true) {
        if (stopped()) return emptyList()
        val source = queue.poll() ?: break
        val run = source.run
        if (!started || SegmentCompare.compare(run.keySegment, run.keyOffset, run.userKeyLength, key) != 0) {
            deletion?.dead?.bury(deletionSize)
            deletion = null
            key = run.userKeyBytes()
            started = true
            settled = false
        } else {
            deletion = null
        }

        val size = run.keyLength + (run.value()?.byteSize() ?: 0L)
        source.dead.pass(size)
        when {
            settled -> source.dead.bury(size)
            run.sequence() <= horizon -> {
                settled = true
                if (run.isDeletion()) {
                    deletion = source
                    deletionSize = size
                }
            }
        }
        run.next()
        if (run.valid) queue += source
    }
    deletion?.dead?.bury(deletionSize)
    return sources.map { it.dead }
}

private class Source(val dead: DeadRows, val run: SegmentRun)
