package com.tracel.engine.rollback.composer

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.rollback.RollbackGenius
import com.tracel.engine.rollback.RollbackHost
import com.tracel.engine.rollback.material.MaterialHalf
import com.tracel.engine.rollback.material.WorldCensus
import com.tracel.engine.rollback.structure.StructureHalf
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.CutShort
import com.tracel.model.rollback.JobStage
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.Recovered
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackResult
import com.tracel.model.rollback.UndoResult
import com.tracel.model.world.LookupRegion
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration

/**
 * Entry point: [plan] reads, [apply] writes, [undo] takes a job back. Nothing else starts a rollback.
 *
 * Apply: preflight -> freeze -> reserve -> ledger + create + prompt destroy in one wait -> items +
 * contested destroy -> save job -> wake redstone.
 *
 * Undo mirrors it: put back -> ledger -> items -> take away. Items move only after the ledger and
 * the created structure — a container that shows up after its contents is empty.
 *
 * Better not to touch composer at all.
 */
public class RollbackComposer(
    internal val host: RollbackHost,
    internal val structureHalf: StructureHalf,
    internal val materialHalf: MaterialHalf,
    internal val worldCensus: WorldCensus,
) : RollbackGenius {
    private val inFlight = AtomicInteger()
    private val gate = AtomicBoolean()
    private val applying = ConcurrentHashMap<Any, Long>()

    @Volatile
    private var unsaved: Set<CutShort> = emptySet()

    override val isRunning: Boolean get() = gate.get() || inFlight.get() > 0

    override val activeRollbacks: List<Long> get() = applying.values.toList()

    override fun claimGate(): Boolean = gate.compareAndSet(false, true)

    override fun releaseGate() {
        gate.set(false)
    }

    override suspend fun plan(
        filter: LookupFilter,
        structure: Boolean,
        material: Boolean,
    ): Planned = planRollback(filter, structure, material)

    override suspend fun <T> holdingStill(region: LookupRegion?, work: suspend () -> T): T =
        structureHalf.holdingArea(region, work)

    override suspend fun apply(planned: Planned, strict: Boolean): RollbackResult = tracked {
        val token = Any()
        applying[token] = planned.taken.size.toLong()
        try {
            applyTracked(planned, strict)
        } finally {
            applying.remove(token)
        }
    }

    override suspend fun undo(job: RollbackJobId): UndoResult = tracked { undoTracked(job) }

    override suspend fun rehearse(time: Duration): Boolean = rehearseTracked(time)

    override suspend fun recover(): List<Recovered> = tracked { recoverTracked() }

    override suspend fun worldSaved(last: Boolean) {
        val over = host.jobs.cutShort().filterTo(HashSet()) { it.stage == JobStage.DONE || it.stage == JobStage.UNDONE }
        val saved = if (last) over else over intersect unsaved
        for (job in saved) host.jobs.settled(job)
        unsaved = over - saved
    }

    override suspend fun lastUndoable(by: HolderId?): RollbackJobId? =
        host.jobs.undoableBy(by, limit = 1).firstOrNull()

    override suspend fun isUndoable(by: HolderId?, job: RollbackJobId): Boolean =
        job in host.jobs.undoableBy(by, limit = host.jobs.depth)

    internal inline fun <T> tracked(block: () -> T): T {
        inFlight.incrementAndGet()
        try {
            return block()
        } finally {
            inFlight.decrementAndGet()
        }
    }
}
