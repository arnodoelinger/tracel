package com.tracel.engine.rollback.composer.undo

import com.tracel.engine.common.io.attempt
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.model.rollback.*
import com.tracel.engine.rollback.approval.Applier
import com.tracel.engine.rollback.approval.Order
import com.tracel.engine.rollback.composer.writing.WorldWriting
import com.tracel.engine.rollback.composer.writing.Written
import com.tracel.engine.rollback.job.RollbackProgress
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.engine.rollback.ledger.undo.UndoLedger
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.material.deltas.hullsEmptiedBy
import com.tracel.engine.rollback.material.deltas.hullsFilledBy
import com.tracel.engine.rollback.material.deltas.moves
import com.tracel.engine.rollback.structure.NOTHING_TO_HANG_ON
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.structure.spawned
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * A job everybody agreed to take back, and how.
 */
internal class UndoOrder(val job: RollbackJobRecord, val plan: UndoPlan) : Order {
    override val steps: List<StructureStep> get() = plan.steps
    override val deltas: Deltas get() = plan.deltas
    override val hulls: List<StructureStep> get() = job.destroy.inverse()
}

/**
 * Takes a job back. The mirror of a rollback.
 */
internal class UndoApplier(
    private val structure: Structures,
    private val material: Materials,
    private val ledger: UndoLedger,
    private val progress: RollbackProgress,
    private val writing: WorldWriting,
) : Applier<UndoOrder, UndoResult> {
    override suspend fun apply(order: UndoOrder): UndoResult {
        val job = order.job
        RollbackTracker.here()?.run {
            begin()
            expect(order.steps.size + order.deltas.moves())
        }
        progress.undoing(job.id)
        val result = writing.of(order.steps) { written -> write(job, order.plan, written) }
        if (result !is UndoResult.Done && result != UndoResult.AlreadyUndone) progress.stays(job.id)
        return result
    }

    private suspend fun write(job: RollbackJobRecord, plan: UndoPlan, written: Written): UndoResult {
        val [restored, moved] = blocksAndLedger(job.id, plan)
        val steps = when (val outcome = moved.getOrNull()) {
            is UndoOutcome.Undone -> outcome.steps
            // An earlier undo got as far as the items, and the job is still on the stack
            is UndoOutcome.AlreadyUndone if progress.itemsBack(job.id) -> null
            else -> {
                putRight(restored, written)
                return refusal(job.id, moved)
            }
        }

        val items = steps?.let { handOut(job, it) }
        val removed = takeAway(plan)
        val hung = hangAgain(plan, restored)
        written += restored.applied
        written += hung.applied
        written += removed.applied
        val drops = items?.let { material.respawnReturnedDrops(steps, job.id, plan.hullPlaces(), it.shortfall) }
        progress.undone(job.id)

        if (items == null || drops == null) return UndoResult.AlreadyUndone
        return UndoResult.Done(
            job = job.id,
            structure = restored.copy(skipped = restored.skipped - restored.bare().toSet()) + hung + removed +
                    StructureReport(emptyList(), plan.left),
            material = RestorationReport(
                failures = items.failures + drops.failures,
                queued = items.queued + drops.queued,
                spilled = items.spilled + drops.spilled,
            ),
            steps = steps,
        )
    }

    // The ledger does not wait for the world: both run side by side, like they do in a rollback
    private suspend fun blocksAndLedger(
        job: RollbackJobId,
        plan: UndoPlan,
    ): Pair<StructureReport, Result<UndoOutcome>> = coroutineScope {
        // Hulls the ledger fills come back empty.
        // What it never booked stays in, or a creative frame would lose it.
        val keepCargoFor = plan.putBack.spawned() - hullsFilledBy(plan.deltas)
        val blocks = async { structure.restore(plan.putBack, StructurePass(driftOnly = true, keepCargoFor = keepCargoFor)) }
        val moving = async { attempt { ledger.undo(job) } }
        blocks.await() to moving.await()
    }

    private suspend fun handOut(job: RollbackJobRecord, steps: List<UndoStep>): RestorationReport {
        val items = material.undoRestore(steps, job.id, job.plan.noiseMints(), asOf = job.executedAtMillis)
        progress.noteItemsBack(job.id)
        if (job.executedAtMillis > 0L) material.rewearUndo(steps, job.executedAtMillis)
        return items
    }

    // What players put into a restored container since is theirs: refuse the cell, never empty it into nothing
    private suspend fun takeAway(plan: UndoPlan): StructureReport = structure.restore(
        plan.takeAway,
        StructurePass(driftOnly = true, dumpHeldCargo = false, ledgerCargoFor = hullsEmptiedBy(plan.deltas)),
    )

    private suspend fun hangAgain(plan: UndoPlan, restored: StructureReport): StructureReport {
        val cells = restored.bare().mapTo(HashSet()) { it.at }
        if (cells.isEmpty()) return StructureReport.empty
        return structure.restore(
            plan.putBack.filter { it is StructureStep.SetBlock && it.at in cells },
            StructurePass(driftOnly = true),
        )
    }

    private fun StructureReport.bare(): List<SkippedStep> = skipped.filter { it.reason == NOTHING_TO_HANG_ON }

    private suspend fun putRight(restored: StructureReport, written: Written) {
        if (restored.applied.isEmpty()) return
        written += structure.restore(restored.applied.inverse(), StructurePass()).applied
    }

    private fun refusal(job: RollbackJobId, moved: Result<UndoOutcome>): UndoResult {
        val outcome = moved.getOrElse { return UndoResult.Failed(it.messageOrName()) }
        return when (outcome) {
            is UndoOutcome.Blocked -> Blocked(outcome.conflicts)
            is UndoOutcome.NotFound -> UndoResult.NotFound
            else -> UndoResult.Failed(
                "an earlier undo of job ${job.raw} took the ledger back and stopped before putting items back; " +
                        "check the holders it touched by hand.",
            )
        }
    }
}
