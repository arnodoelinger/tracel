package com.tracel.engine.rollback.composer

import com.tracel.engine.rollback.involution.InvolutionPlanner
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.blockPos
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.Blocked
import com.tracel.model.rollback.InvolutionOutcome
import com.tracel.model.rollback.InvolutionStep
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.Refused
import com.tracel.model.rollback.RestorationReport
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackJobRecord
import com.tracel.model.rollback.SkippedStep
import com.tracel.model.rollback.StructurePass
import com.tracel.model.rollback.StructureReport
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.UndoResult
import com.tracel.model.rollback.inverse
import com.tracel.model.rollback.loose
import com.tracel.model.rollback.noiseMints
import com.tracel.model.rollback.placedHolder
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.platform.common.collection.CellSet
import com.tracel.platform.common.failure.attempt
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.*

private const val MATERIAL_RETURNED = Int.MAX_VALUE

public suspend fun RollbackComposer.undoTracked(job: RollbackJobId): UndoResult {
    val record = host.jobs.find(job) ?: return UndoResult.NotFound
    if (!host.jobs.isUndoable(job)) return UndoResult.AlreadyUndone

    val mine by lazy { Touched(record) }

    val newer = host.jobs.undoable(limit = host.jobs.depth * host.jobs.depth)
        .filter { it.raw > job.raw }
        .filter { other -> host.jobs.find(other)?.let { mine.meets(it) } ?: false }

    if (newer.isNotEmpty()) return UndoResult.OutOfOrder(job, newer)

    val takeAwayAll = record.create.inverse()

    val materialSteps = InvolutionPlanner(host.ledger).plan(record)
    val noise = record.plan.noiseMints()
    val undoDeltas = materialHalf.deltasForUndo(materialSteps, noise)

    // Taking a hull or container away that still holds items would destroy them, or leave both it and its item. So it
    // stays: the undo takes back what the rollback gave it and leaves what was put in since, which is theirs. Counted
    // as the ledger will: folded noise mints leave the books too, not only the world
    val bookDeltas = if (noise.isEmpty()) undoDeltas else materialHalf.deltasForUndo(materialSteps, emptySet())
    val holding = host.leftHolding(takeAwayAll, bookDeltas)
    val [staying, takeAway] = if (holding.isEmpty()) emptyList<StructureStep>() to takeAwayAll
    else takeAwayAll.setAside(holding.places()) { host.cargoHolders(it)?.second in holding }

    // A placed hull the ledger cannot give its item back to (the player used it since) stays gone: bringing it back
    // beside the item would be a copy
    val itemBack = materialSteps.mapNotNullTo(HashSet()) { (it as? InvolutionStep.Return)?.to }
    val bookedAt = record.plan.holders
    val destroyed = record.destroy.inverse()
    val [unbacked, putBack] = destroyed.setAside(bookedAt.places()) { step ->
        val placed = step.placedHolder()
        // A removal, or a block going back as air, has no item to be a copy of
        val hasItem = step !is StructureStep.RemoveEntity && !(step is StructureStep.SetBlock && host.isAirLike(step.target))
        hasItem && placed in bookedAt && placed !in itemBack
    }
    val notBrought = StructureReport(
        emptyList(),
        unbacked.map {
            SkippedStep(
                it.at,
                "its item is no longer where the rollback left it, so it was not brought back."
            )
        } + staying.map {
            SkippedStep(it.at, "it holds items that were put in after the rollback, so it stays where it is.")
        },
    )

    val writing = Joined.of(putBack, takeAway)
    (structureHalf.preflight(writing) as? Refused)?.let { return it }
    (materialHalf.preflight(undoDeltas) as? Refused)?.let { return it }

    // Where a hull that does not come back last stood: what it was owed then lands on the ground there
    for (step in destroyed.loose()) if (step is StructureStep.SpawnEntity) host.rememberHull(step.entity, step.at)

    return host.whileFrozen(undoDeltas.keys) {
        // Fluids held still while the job is taken back, woken once it is
        val written = ArrayList<List<StructureStep>>()
        host.jobs.undoing(job)
        var planning: Map<WorldId, CellSet>? = null
        val result = structureHalf.holdingFluids(writing) { cells ->
            planning = cells
            undoFrozen(
                job = job,
                record = record,
                putBack = putBack,
                takeAway = takeAway,
                undoDeltas = undoDeltas,
                notBrought = notBrought,
                written = written,
            )
        }
        val settling = Joined.of(written)
        val cells = planning.takeIf { settling.size == writing.size }
        host.scope.launch { structureHalf.settleFluids(settling, cells = cells) }
        if (result !is UndoResult.Done && result != UndoResult.AlreadyUndone) host.jobs.stays(job)
        result
    }
}

private fun Set<HolderId>.places(): Set<BlockPos> = mapNotNullTo(HashSet()) { it.blockPos() }

private suspend fun RollbackComposer.undoFrozen(
    job: RollbackJobId,
    record: RollbackJobRecord,
    putBack: List<StructureStep>,
    takeAway: List<StructureStep>,
    undoDeltas: Map<HolderId, Map<ItemKey, Long>>,
    notBrought: StructureReport,
    written: MutableList<List<StructureStep>>,
): UndoResult {

    // Strip ledger-filled hulls; keep unbooked snapshot cargo or undo empties the creative frame
    val undoFedByLedger = filledByLedger(undoDeltas)
    val undoKeepCargoFor = putBack.loose().asSequence()
        .filterIsInstance<StructureStep.SpawnEntity>()
        .map { it.entity }
        .filterNot { it in undoFedByLedger }
        .toHashSet()
    val undoLedgerCargoFor = emptiedByLedger(undoDeltas)

    // The ledger does not wait on the world: put-back and the books run side by side, like a forward apply
    val [restored, undone] = coroutineScope {
        val putting = async {
            structureHalf.restore(putBack, StructurePass(
                force = true,
                driftOnly = true, keepCargoFor = undoKeepCargoFor
            ))
        }
        val ledger = async {
            attempt {
                host.undo.undo(job)
            }
        }
        putting.await() to ledger.await()
    }

    // Structure already put back, so ledger may refuse. Inverse on Blocked / NotFound too, not only athrow
    suspend fun putBackAgain() {
        if (restored.applied.isNotEmpty()) {
            val inverted = structureHalf.restore(restored.applied.inverse(), StructurePass(force = true))
            written.add(inverted.applied)
        }
    }

    val outcome = undone.getOrElse { failure ->
        putBackAgain()
        return UndoResult.Failed(failure.message ?: failure.toString())
    }

    // What players put into a restored container since is theirs: refuse the cell, never empty it into nothing
    val takingAway = StructurePass(force = true, driftOnly = true, dumpHeldCargo = false, ledgerCargoFor = undoLedgerCargoFor)

    return when (outcome) {
        is InvolutionOutcome.Undone -> {
            (val failures, val queued, val spilled, val shortfall) = materialHalf.undoRestore(outcome.steps, job, record.plan.noiseMints(), asOf = record.executedAtMillis)
            host.journal.markCompleted(job, MATERIAL_RETURNED)
            if (record.executedAtMillis > 0L) materialHalf.rewearUndo(outcome.steps, record.executedAtMillis)
            val removed = structureHalf.restore(takeAway, takingAway)
            written += listOf(restored.applied, removed.applied)

            // Return-to-vanished-drop from an entity hull
            val hullAt = HashMap<UUID, HolderId>()
            for (step in takeAway.loose()) {
                if (step is StructureStep.RemoveEntity) {
                    hullAt[step.entity] = HolderId.Block(step.at.world, step.at.x, step.at.y, step.at.z)
                }
            }
            (val failures1 = failures, val queued1 = queued, val spilled1 = spilled) = materialHalf.respawnReturnedDrops(outcome.steps, job, hullAt, shortfall)
            host.jobs.undone(job)
            host.rolledBack.restore(job.raw)

            wakeLater(Joined.of(restored.applied, removed.applied))
            UndoResult.Done(
                job = job,
                structure = restored + removed + notBrought,
                material = RestorationReport(
                    failures + failures1,
                    queued + queued1,
                    spilled + spilled1,
                ),
                steps = outcome.steps,
            )
        }

        // Ledger already undone, job still on the stack: finish takeAway
        is InvolutionOutcome.AlreadyUndone -> if (host.journal.isCompleted(job, MATERIAL_RETURNED)) {
            val removed = structureHalf.restore(takeAway, takingAway)
            written += listOf(restored.applied, removed.applied)
            host.jobs.undone(job)
            host.rolledBack.restore(job.raw)
            UndoResult.AlreadyUndone
        } else {
            putBackAgain()
            UndoResult.Failed(
                "an earlier undo of job ${job.raw} took the ledger back and stopped before putting items back; " +
                        "check the holders it touched by hand.",
            )
        }

        is InvolutionOutcome.Blocked -> {
            putBackAgain()
            Blocked(outcome.conflicts)
        }

        InvolutionOutcome.NotFound -> {
            putBackAgain()
            UndoResult.NotFound
        }
    }
}
