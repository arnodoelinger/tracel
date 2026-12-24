package com.tracel.engine.rollback.composer.apply

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.Blocked
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.PreparedPlan
import com.tracel.engine.model.rollback.Reservation
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackResult
import com.tracel.engine.model.rollback.SkippedStep
import com.tracel.engine.model.rollback.StructureReport
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.rollback.placedHolder
import com.tracel.engine.rollback.approval.Applier
import com.tracel.engine.rollback.approval.Approver
import com.tracel.engine.rollback.composer.writing.OrderGate
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.engine.rollback.ledger.plan.asRun
import com.tracel.engine.rollback.material.Cargo
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.structure.structure
import com.tracel.engine.store.Counters

private const val STALE_RETRIES = 3

/**
 * A plan somebody wants in the world. A [strict] one leaves alone whatever has changed since.
 */
internal class RollbackRequest(val planned: Planned, val strict: Boolean)

/**
 * Decides whether a plan may go into the world: both halves have a say, its holders are frozen,
 * its lots reserved.
 *
 * Nothing moves until all of that is through.
 */
internal class RollbackApprover(
    private val gate: OrderGate,
    private val material: Materials,
    private val cargo: Cargo,
    private val layouts: Layouts,
    private val ledger: RollbackLedger,
    private val counters: Counters,
) : Approver<RollbackRequest, RollbackOrder, RollbackResult> {
    private sealed interface Attempt {
        /**
         * The plan is complete.
         */
        class Over(val result: RollbackResult) : Attempt

        /**
         * Items moved between planning and reserving, and the plan is another one now.
         */
        class Outdated(val replan: RollbackPlan, val replannedAt: Long?) : Attempt
    }

    override suspend fun approve(
        asked: RollbackRequest,
        applier: Applier<RollbackOrder, RollbackResult>,
    ): RollbackResult {
        var plan = asked.planned
        val left = ArrayList<SkippedStep>()
        repeat(STALE_RETRIES) {
            var deltas = material.deltasFor(plan.composite.material, plan.target)

            // A hull or container that will refuse to go must not have its item handed back either, or both exist
            val full = cargo.leftIn(plan.composite.destroy, deltas)
            if (full.isNotEmpty()) {
                plan.composite.destroy.filter { it.placedHolder() in full }
                    .mapTo(left) { SkippedStep(it.at, "still holds material nobody withdrew") }
                plan = plan.without(full)
                deltas = material.deltasFor(plan.composite.material, plan.target)
            }
            val draft = Draft(plan, deltas)
            gate.refusal(draft)?.let { return it }

            when (val outcome = gate.holding(draft) { attempt(draft, asked.strict, applier) }) {
                is Attempt.Over -> return outcome.result.withLeft(left)
                is Attempt.Outdated -> plan = plan.copy(
                    composite = plan.composite.copy(material = outcome.replan),
                    witness = outcome.replannedAt,
                )
            }
        }
        return RollbackResult.Stale
    }

    private suspend fun attempt(
        draft: Draft,
        strict: Boolean,
        applier: Applier<RollbackOrder, RollbackResult>,
    ): Attempt {
        val planned = draft.planned
        val job = counters.nextRollbackJobId()
        val startedAtMillis = System.currentTimeMillis()
        val layout = layouts.of(planned.composite, draft.deltas, strict)

        val granted = when (val reservation = reserve(job, planned)) {
            null -> null
            is Reservation.Granted -> reservation
            is Reservation.Blocked -> return Attempt.Over(Blocked(reservation.conflicts))
            is Reservation.Stale -> return Attempt.Outdated(reservation.replan, reservation.replannedAt)
        }
        val record = RollbackJobRecord(
            id = job,
            plan = granted?.plan ?: planned.composite.material,
            target = planned.target,
            create = planned.composite.create,
            destroy = planned.composite.destroy,
            targetTimeMillis = planned.targetTimeMillis,
            executedAtMillis = startedAtMillis,
            by = planned.by,
        )
        val order = RollbackOrder(
            draft = draft,
            job = record,
            reservation = granted,
            layout = layout,
        )
        return Attempt.Over(applier.apply(order))
    }

    private suspend fun reserve(job: RollbackJobId, planned: Planned): Reservation? {
        if (planned.roots.isEmpty()) return null
        return ledger.reserve(
            job = job,
            rootLots = planned.roots,
            target = planned.target,
            vanished = planned.vanished,
            prepared = planned.witness?.let { PreparedPlan(planned.composite.material, it) },
            structural = planned.structural,
            covered = planned.covered,
        )
    }
}

private fun RollbackResult.withLeft(left: List<SkippedStep>): RollbackResult =
    if (this !is RollbackResult.Done || left.isEmpty()) this
    else copy(structure = structure + StructureReport(emptyList(), left))

private fun Planned.without(placed: Set<HolderId>): Planned {
    val steps = composite.material.steps.filterNot { it.asRun()?.holder in placed }
    val destroy = Joined.of(composite.destroy.parts().map { part ->
        if (part.none { it.placedHolder() in placed }) part else part.filterNot { it.placedHolder() in placed }
    })
    return copy(
        composite = composite.copy(destroy = destroy, material = composite.material.copy(steps = steps)),
        covered = covered?.minus(placed),
    )
}
