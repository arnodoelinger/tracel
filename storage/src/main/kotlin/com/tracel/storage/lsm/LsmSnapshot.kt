package com.tracel.storage.lsm

import com.tracel.storage.ffm.SegmentCompare
import com.tracel.storage.lsm.iter.InternalKeys
import com.tracel.storage.lsm.iter.MergingRunCursor
import com.tracel.storage.lsm.memtable.MemTable
import com.tracel.storage.lsm.table.SegmentRun
import com.tracel.storage.lsm.version.VersionSnapshot
import com.tracel.storage.spi.EngineCursor
import com.tracel.storage.spi.EngineSnapshot
import java.lang.foreign.MemorySegment
import java.util.*

/**
 * One consistent view of the store, for as long as somebody holds it.
 *
 * The read path, and it takes no lock at all. Everything it needs is the [VersionSnapshot] it pinned.
 *
 * @see SegmentRetirement
 */
internal class LsmSnapshot(
    private val engine: LsmEngine,
    private val pinned: VersionSnapshot,
    private val at: Long,
    private val generation: Long,
) : EngineSnapshot {
    private var closed = false

    override fun get(key: ByteArray): MemorySegment? {
        // Skip lists first: they hold the newest writes, and answering from one costs no file
        // access at all.
        for (table in pinned.memTables()) {
            val node = table.find(key, at)
            if (node != MemTable.NOT_FOUND) return if (table.isDeletion(node)) null else table.valueOf(node)
        }

        val target = InternalKeys.seekTarget(key)
        val filtered = engine.config.pointRead(if (key.isEmpty()) -1 else key[0].toInt() and 0xFF)
        var found = false
        var newest = Long.MIN_VALUE
        var answer: MemorySegment? = null
        var settled = false
        for (segment in pinned.orderedSegments) {
            if (settled && !segment.meta.isHistory) continue
            if (!segment.inRange(key) || (filtered && !segment.mightContain(key))) continue
            val run = SegmentRun(segment)
            run.seek(target, target.size)
            // Versions of one key sit together, newest first. Walk past the ones this reader is
            // too old to see, and stop at the first it can.
            while (run.valid && run.userKeyLength == key.size &&
                SegmentCompare.compare(run.keySegment, run.keyOffset, key.size, key) == 0
            ) {
                val sequence = run.sequence()
                if (sequence <= at) {
                    if (!found || sequence > newest) {
                        found = true
                        newest = sequence
                        answer = if (run.isDeletion()) null else run.value()
                    }
                    if (!segment.meta.isHistory) settled = true
                    break
                }
                run.next()
            }
        }
        return answer
    }

    override fun scan(prefix: ByteArray, from: ByteArray, to: ByteArray?): EngineCursor {
        val runs = pinned.runs(from, prefix, to)
        val target = InternalKeys.seekTarget(from)
        runs.forEach { it.seek(target) }
        return MergingRunCursor(runs, prefix, at, to) { }
    }

    override fun splitKeys(prefix: ByteArray, from: ByteArray, to: ByteArray?, parts: Int): List<ByteArray> {
        if (parts < 2) return emptyList()
        val starts = ArrayList<ByteArray>()
        for (segment in pinned.segments) {
            if (segment.mayHoldFrom(from, prefix)) segment.blockKeys(prefix, from, to, starts)
        }
        if (starts.size < 2) return emptyList()
        starts.sortWith(Arrays::compareUnsigned)
        val out = ArrayList<ByteArray>(parts - 1)
        for (i in 1 until parts) {
            val key = starts[(i.toLong() * starts.size / parts).toInt()]
            if (Arrays.compareUnsigned(key, out.lastOrNull() ?: from) > 0) out += key
        }
        return out
    }

    override fun close() {
        if (closed) return
        closed = true
        engine.releaseSnapshot(generation, at)
    }

    /**
     * Only segment [id] of what this snapshot pinned, from [prefix] on; `null` if it was never part of it.
     */
    internal fun scanSegment(id: Long, prefix: ByteArray): EngineCursor? {
        val reader = pinned.segments.firstOrNull { it.meta.id == id } ?: return null
        val run = SegmentRun(reader)
        run.seek(InternalKeys.seekTarget(prefix))
        return MergingRunCursor(arrayOf(run), prefix, at) { }
    }
}
