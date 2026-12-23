package com.tracel.engine.rollback.composer

import com.tracel.annotations.Unstable
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.Blocked
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.PreparedPlan
import com.tracel.model.rollback.Refused
import com.tracel.model.rollback.Reservation
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackJobRecord
import com.tracel.model.rollback.RollbackResult
import com.tracel.model.rollback.RollbackStep
import com.tracel.model.rollback.SkippedStep
import com.tracel.model.rollback.StructurePass
import com.tracel.model.rollback.StructureReport
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.inverse
import com.tracel.model.rollback.loose
import com.tracel.model.rollback.parts
import com.tracel.model.rollback.placedHolder
import com.tracel.model.world.WorldId
import com.tracel.platform.common.collection.CellSet
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Unstable
private const val STALE_RETRIES = 3

private class Written(val first: FirstWait, val inverted: StructureReport?, val later: MaterialWait?)

/**
 * Preflight both halves, then freeze and hand off. Nothing moves until both preflights pass.
 */
public suspend fun RollbackComposer.applyTracked(planned: Planned, strict: Boolean): RollbackResult {
    (val create, val destroy) = planned.composite
    val allStructure = Joined.of(create, destroy)

    (structureHalf.preflight(allStructure) as? Refused)?.let { return it }

    var attempt = planned
    val left = ArrayList<SkippedStep>()
    repeat(STALE_RETRIES) {
        var deltas =
            materialHalf.deltasFor(attempt.composite.material, attempt.target)

        // A hull or container that will refuse to go must not have its item handed back either, or both exist
        val refused = host.leftHolding(attempt.composite.destroy, deltas)
        if (refused.isNotEmpty()) {
            left += attempt.composite.destroy.filter { it.placedHolder() in refused }
                .map { SkippedStep(it.at, "still holds material nobody withdrew") }
            attempt = attempt.without(refused)
            deltas = materialHalf.deltasFor(attempt.composite.material, attempt.target)
        }
        (materialHalf.preflight(deltas) as? Refused)?.let { return it }

        val held = deltas.filter { [holder, moved] -> holder !is HolderId.Player || moved.values.any { it < 0L } }.keys
        var stale: Reservation.Stale? = null
        val result = host.whileFrozen(held) { applyReserved(attempt, strict, deltas) { stale = it } }
        (val replan, val replannedAt) = stale ?: return if (result is RollbackResult.Done && left.isNotEmpty()) {
            result.copy(structure = result.structure + StructureReport(emptyList(), left))
        } else {
            result
        }
        attempt = attempt.copy(composite = attempt.composite.copy(material = replan), witness = replannedAt)
    }
    return RollbackResult.Stale
}

/**
 * Physics was off while writing: redstone wakes on its own time, and nothing waits on it.
 */
internal fun RollbackComposer.wakeLater(written: List<StructureStep>) {
    val waking = host.redstoneCells(written).toList()
    if (waking.isNotEmpty()) host.scope.launch { structureHalf.wakeRedstone(waking.asSequence()) }
}

/**
 * Nothing of [job] is left in the world: nothing of it stays on disk.
 */
internal suspend fun RollbackComposer.forget(job: RollbackJobId) {
    host.jobs.markUndone(job)
    host.rolledBack.restore(job.raw)
}

/**
 * Reserve, run both waits, then restore whatever structure moved if the ledger failed.
 */
private suspend fun RollbackComposer.applyReserved(
    planned: Planned,
    strict: Boolean,
    deltas: Map<HolderId, Map<ItemKey, Long>>,
    onStale: (Reservation.Stale) -> Unit,
): RollbackResult {
    (val create, val material, val destroy) = planned.composite

    val job = host.counters.nextRollbackJobId()
    val startedAtMillis = System.currentTimeMillis()

    val layout = layoutOf(planned, deltas)
    for (step in create.loose()) if (step is StructureStep.SpawnEntity) host.rememberHull(step.entity, step.at)

    // Reserve before any block moves.
    // Mid-apply refusal left a half-restored world.
    val reservation = if (planned.roots.isEmpty()) null else host.rollback.reserve(
        job,
        planned.roots,
        planned.target,
        planned.vanished,
        prepared = planned.witness?.let { PreparedPlan(material, it) },
        structural = planned.structural,
        covered = planned.covered,
    )
    when (reservation) {
        null, is Reservation.Granted -> Unit
        is Reservation.Blocked -> return Blocked(reservation.conflicts)
        is Reservation.Stale -> {
            onStale(reservation)
            return RollbackResult.Stale
        }
    }

    val record = RollbackJobRecord(
        id = job,
        plan = reservation?.plan ?: material,
        target = planned.target,
        create = create,
        destroy = destroy,
        targetTimeMillis = planned.targetTimeMillis,
        executedAtMillis = startedAtMillis,
        by = planned.by,
    )

    // Fluids held still from the first write to the last, the inverse of a failed ledger included
    val writing = Joined.of(create, destroy)
    var planning: Map<WorldId, CellSet>? = null
    val held = structureHalf.holdingFluids(writing) { cells ->
        planning = cells
        val first = try {
            ledgerAndStructure(
                planned = planned,
                strict = strict,
                deltas = deltas,
                layout = layout,
                reservation = reservation,
                record = record,
            )
        } catch (failure: Throwable) {
            if (reservation is Reservation.Granted) host.rollback.cancel(reservation)
            throw failure
        }
        if (first.ledgerFailure != null) {
            // Ledger failed: inverse structure outside the canceled scope
            val applied = Joined.of(first.created.applied, first.destroyedPrompt.applied)
            val inverted = if (applied.isEmpty()) null else {
                structureHalf.restore(applied.inverse(), StructurePass(force = true))
            }
            Written(first, inverted, null)
        } else {
            val later = materialAndContested(
                planned = planned,
                strict = strict,
                deltas = deltas,
                layout = layout,
                record = record,
                first = first,
            )
            Written(first, null, later)
        }
    }
    val first = held.first

    first.ledgerFailure?.let { failure ->
        withContext(NonCancellable) { forget(job) }
        structureHalf.letGoOfArea()
        held.inverted?.let { inverted ->
            structureHalf.settleFluids(inverted.applied)
            val waking = host.redstoneCells(inverted.applied).toList()
            if (waking.isNotEmpty()) structureHalf.wakeRedstone(waking.asSequence())
        }
        throw failure
    }

    val later = checkNotNull(held.later) { "The ledger went through, so the material half ran." }
    val destroyed = first.destroyedPrompt + later.extra
    structureHalf.letGoOfArea()
    val settling = Joined.of(first.created.applied, destroyed.applied)
    val cells = planning.takeIf { settling.size == writing.size }
    host.scope.launch { structureHalf.settleFluids(settling, planned.asItStood, cells) }

    wakeLater(settling)

    val structure = first.created + destroyed
    host.leftUndone(structure.skipped, later.material.failures)
    return RollbackResult.Done(job, planned, structure, later.material)
}

private fun Planned.without(placed: Set<HolderId>): Planned {
    val steps = composite.material.steps.filterNot { step ->
        when (step) {
            is RollbackStep.Take -> step.holder in placed
            is RollbackStep.TakeRun -> step.holder in placed
            else -> false
        }
    }
    return copy(
        composite = composite.copy(
            destroy = Joined.of(composite.destroy.parts().map { part ->
                if (part.none { it.placedHolder() in placed }) part else part.filterNot { it.placedHolder() in placed }
            }),
            material = composite.material.copy(steps = steps),
        ),
        covered = covered?.minus(placed),
    )
}
