package com.tracel.engine.rollback.composer

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.log.lookup.LookupRegion
import com.tracel.engine.rollback.RollbackHost
import com.tracel.model.holder.HolderId
import com.tracel.model.rollback.RollbackJobId
import com.tracel.engine.rollback.RollbackGenius
import com.tracel.engine.rollback.material.MaterialHalf
import com.tracel.engine.rollback.result.outcome.Planned
import com.tracel.engine.rollback.result.outcome.RollbackResult
import com.tracel.engine.rollback.result.outcome.UndoResult
import com.tracel.engine.rollback.structure.StructureHalf
import com.tracel.engine.rollback.survey.WorldCensus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private const val UNDO_LOOKBACK = 64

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

    override val isRunning: Boolean get() = gate.get() || inFlight.get() > 0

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

    private val applying = ConcurrentHashMap<Any, Long>()

    override val activeRollbacks: List<Long> get() = applying.values.toList()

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

    override suspend fun lastUndoable(by: HolderId?): RollbackJobId? =
        host.jobs.undoableBy(by, limit = 1).firstOrNull()

    override suspend fun isUndoable(by: HolderId?, job: RollbackJobId): Boolean =
        job in host.jobs.undoableBy(by, limit = UNDO_LOOKBACK)

    internal inline fun <T> tracked(block: () -> T): T {
        inFlight.incrementAndGet()
        try {
            return block()
        } finally {
            inFlight.decrementAndGet()
        }
    }
}
