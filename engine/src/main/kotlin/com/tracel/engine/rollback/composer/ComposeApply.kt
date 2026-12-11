package com.tracel.engine.rollback.composer

import com.tracel.annotations.Unstable
import com.tracel.engine.rollback.job.Reservation
import com.tracel.engine.rollback.plan.PreparedPlan
import com.tracel.engine.rollback.plan.step.RollbackStep
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.engine.rollback.structure.inverse
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.engine.rollback.result.outcome.*
import com.tracel.engine.rollback.result.report.SkippedStep
import com.tracel.engine.rollback.result.report.StructureReport
import com.tracel.engine.rollback.structure.StructurePass
import kotlinx.coroutines.launch

@Unstable
private const val STALE_RETRIES = 3

/**
 * Preflight both halves, then freeze and hand off. Nothing moves until both preflights pass.
 */
public suspend fun RollbackComposer.applyTracked(planned: Planned, strict: Boolean): RollbackResult {
    (val create, val destroy) = planned.composite
    val allStructure = create + destroy

    when (val preflight = structureHalf.preflight(allStructure)) {
        is Refused -> return preflight
        PreflightResult.Ok -> Unit
    }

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
        when (val preflight = materialHalf.preflight(deltas)) {
            is Refused -> return preflight
            PreflightResult.Ok -> Unit
        }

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
    for (step in create) if (step is StructureStep.SpawnEntity) rememberHull(step)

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

    // Fluids held still from the first write to the last, the inverse of a failed ledger included
    val held = structureHalf.holdingFluids(create + destroy) {
        val first = try {
            ledgerAndStructure(planned, strict, deltas, layout, reservation)
        } catch (failure: Throwable) {
            if (reservation is Reservation.Granted) host.rollback.cancel(reservation)
            throw failure
        }
        if (first.ledgerFailure != null) {
            // Ledger failed: inverse structure outside the canceled scope
            val applied = first.created.applied + first.destroyedPrompt.applied
            val inverted = if (applied.isEmpty()) null else {
                structureHalf.restore(applied.map { it.inverse() }, StructurePass(force = true))
            }
            Written(first, inverted, null)
        } else {
            Written(first, null, materialAndContested(planned, strict, deltas, layout, job, startedAtMillis, first))
        }
    }
    val first = held.first

    first.ledgerFailure?.let { failure ->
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
    val settling = first.created.applied + destroyed.applied
    host.scope.launch { structureHalf.settleFluids(settling, planned.asItStood) }

    val waking = host.redstoneCells(first.created.applied + destroyed.applied).toList()
    if (waking.isNotEmpty()) host.scope.launch { structureHalf.wakeRedstone(waking.asSequence()) }

    host.rolledBack.mark(job.raw, planned.taken, System.currentTimeMillis())

    val structure = first.created + destroyed
    host.leftUndone(structure.skipped, later.material.failures)
    return RollbackResult.Done(job, planned, structure, later.material)
}

private class Written(val first: FirstWait, val inverted: StructureReport?, val later: MaterialWait?)

private fun StructureStep.placedHolder(): HolderId? = when (this) {
    is StructureStep.RemoveEntity -> HolderId.PlacedEntity(entity)
    is StructureStep.SetBlock -> HolderId.PlacedBlock(at.world, at.x, at.y, at.z)
    else -> null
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
            destroy = composite.destroy.filterNot { it.placedHolder() in placed },
            material = composite.material.copy(steps = steps),
        ),
        covered = covered?.minus(placed),
    )
}
