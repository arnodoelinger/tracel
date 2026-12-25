package com.tracel.engine.world.memory

import com.tracel.annotations.RunsOn
import com.tracel.annotations.SingleWriter
import com.tracel.annotations.ThreadContext
import com.tracel.engine.common.SingleWriterGuard
import com.tracel.engine.log.TileReaders
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.HistoryWalk
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.model.world.WorldChange
import com.tracel.tests.support.NamespacedNames
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap

/**
 * In-memory [WorldLog], the reference the stored one is checked against.
 *
 * Changes are kept newest first, both overall and per cell, so that asking what happened at a cell is a read from the
 * front. Names are matched by [NamespacedNames].
 */
@SingleWriter
@RunsOn(ThreadContext.STORAGE)
class InMemoryWorldLog : WorldLog {
    private val writer = SingleWriterGuard()

    private val bySeq = ConcurrentSkipListMap<Long, WorldChange>()
    private val byPos = ConcurrentHashMap<BlockPos, ConcurrentSkipListMap<Long, WorldChange>>()

    override suspend fun append(change: WorldChange) {
        writer.checkIn()
        val key = descKey(change.seq.raw)
        check(bySeq.putIfAbsent(key, change) == null) {
            "world change at ${change.seq} already appended; the log is append-only."
        }
        var column = byPos[change.at]
        if (column == null) {
            column = ConcurrentSkipListMap()
            byPos[change.at] = column
        }
        column[key] = change
    }

    override suspend fun beganAt(): Long? = bySeq.values.lastOrNull()?.epochMillis

    override suspend fun at(pos: BlockPos, limit: Int): List<WorldChange> {
        if (limit <= 0) return emptyList()
        val column = byPos[pos] ?: return emptyList()
        if (column.isEmpty()) return emptyList()
        return HeadView(column, limit) // Do not use [i]
    }

    override suspend fun walk(filter: LookupFilter, belowMillis: Long, belowSeq: Long): HistoryWalk<WorldChange> =
        error("Nothing pages through a log in memory.")

    override suspend fun entityEnds(filter: LookupFilter): List<WorldChange> =
        error("Nothing plans a rollback from a log in memory.")

    override suspend fun <T : Any> tiles(filters: List<LookupFilter>, whole: Boolean, readers: TileReaders<T>): List<T> =
        error("Nothing plans a rollback from a log in memory.")

    override suspend fun query(filter: LookupFilter): List<WorldChange> {
        if (filter.limit <= 0) return emptyList()
        var skipped = 0
        var out: ArrayList<WorldChange>? = null
        for (change in bySeq.values) {
            if (!change.matches(filter)) continue
            if (skipped < filter.offset) {
                skipped++
                continue
            }
            val dest = out
            if (dest == null) {
                val created = ArrayList<WorldChange>(pageCapacity(filter.limit))
                created.add(change)
                out = created
                if (filter.limit == 1) return created
            } else {
                dest.add(change)
                if (dest.size == filter.limit) return dest
            }
        }
        return out ?: emptyList()
    }

    /**
     * Every change, newest first. For tests.
     */
    fun all(): Collection<WorldChange> = bySeq.values

    private fun WorldChange.matches(filter: LookupFilter): Boolean {
        if (cause.isBookkeeping) return false
        if (!filter.admitsTime(epochMillis)) return false
        if (!filter.admitsCause(cause, filter.worldCauses ?: filter.causes)) return false
        if (filter.actions.isNotEmpty() && action !in filter.actions) return false

        val by = causedBy
        if (filter.holders.isNotEmpty() && (by == null || by !in filter.holders)) return false
        if (by != null && by in filter.excludedHolders) return false

        if (filter.world != null && at.world != filter.world) return false
        val region = filter.region
        if (region != null && !region.contains(at)) return false

        val materials = filter.materials
        if (materials.isNotEmpty()) {
            val subject = subject
            if (subject !is ChangeSubject.Block) return false
            if ((materials + filter.blockMaterials).none { subject.matchesMaterial(it) }) return false
        }

        return true
    }

    private fun ChangeSubject.Block.matchesMaterial(material: String): Boolean =
        NamespacedNames.matches(before.data.value, material) || NamespacedNames.matches(after.data.value, material)

    companion {
        private fun pageCapacity(limit: Int): Int = if (limit in 1..1024) limit else 8
    }
}

private fun descKey(seq: Long): Long = Long.MAX_VALUE - seq
