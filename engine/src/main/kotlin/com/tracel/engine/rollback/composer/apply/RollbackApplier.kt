package com.tracel.engine.rollback.composer.apply

import com.tracel.engine.common.io.attempt
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.EntityCensus
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.Reservation
import com.tracel.engine.model.rollback.RestorationReport
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackResult
import com.tracel.engine.model.rollback.SkippedStep
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureReport
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.inverse
import com.tracel.engine.rollback.approval.Applier
import com.tracel.engine.rollback.approval.Order
import com.tracel.engine.rollback.composer.writing.WorldWriting
import com.tracel.engine.rollback.job.RollbackProgress
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.material.wear.rewear
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.structure.structure
import com.tracel.engine.rollback.world.Rules
import com.tracel.engine.rollback.world.World
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * A plan, and the items it would move.
 */
internal class Draft(val planned: Planned, override val deltas: Deltas) : Order {
    override val steps: List<StructureStep> = planned.composite.structure()
    override val hulls: List<StructureStep> get() = planned.composite.create

    // A player who only receives may go on playing
    override val frozen: Set<HolderId>
        get() = deltas.filter { [holder, moved] -> holder !is HolderId.Player || moved.values.any { it < 0L } }.keys
}

/**
 * A [draft] everybody has agreed to.
 */
internal class RollbackOrder(
    val draft: Draft,
    val job: RollbackJobRecord,
    val reservation: Reservation.Granted?,
    val layout: ApplyLayout,
) : Order by draft {
    val planned: Planned get() = draft.planned
}

/**
 * Brings a [RollbackOrder] into the world, in two waits: first the ledger and every block that depends
 * on nothing, then the items and whatever had to wait for them.
 */
internal class RollbackApplier(
    private val structure: Structures,
    private val material: Materials,
    private val ledger: RollbackLedger,
    private val progress: RollbackProgress,
    private val writing: WorldWriting,
    private val live: World,
    private val rules: Rules,
) : Applier<RollbackOrder, RollbackResult> {
    private class First(
        val ledger: Result<Unit>,
        val created: StructureReport,
        val removed: StructureReport,
        val census: EntityCensus,
    )

    override suspend fun apply(order: RollbackOrder): RollbackResult {
        val done = writing.of(order.steps) { written ->
            val first = try {
                ledgerAndBlocks(order)
            } catch (failure: Throwable) {
                giveUpReservation(order)
                throw failure
            }
            first.ledger.exceptionOrNull()?.let { failure ->
                written += takeBack(order, first)
                return@of Result.failure(failure)
            }
            val result = itemsAndTheRest(order, first)
            written += result.structure.applied
            written.asItStood = order.planned.asItStood
            Result.success(result)
        }.getOrThrow()
        live.leftUndone(done.structure.skipped, done.material.failures)
        return done
    }

    private suspend fun ledgerAndBlocks(order: RollbackOrder): First = coroutineScope {
        val layout = order.layout
        // Kept as a result: thrown out of the async it would cancel the blocks midway
        val moving = async { attempt { moveLedger(order) } }
        val creating = async { structure.restore(layout.createNow, layout.creating) }
        val census = async { material.locate(order.deltas, layout.respawning) }
        val removing = async { structure.restore(layout.prompt, layout.removing) }
        First(
            created = creating.await(),
            removed = removing.await(),
            ledger = moving.await(),
            census = census.await(),
        )
    }

    // The ledger moves only once the job is on disk
    private suspend fun moveLedger(order: RollbackOrder) {
        try {
            progress.begin(order.job, order.planned.taken)
        } catch (failure: Throwable) {
            withContext(NonCancellable) { giveUpReservation(order) }
            throw failure
        }
        if (order.reservation != null) {
            val _ = ledger.apply(order.reservation, order.planned.target)
        }
    }

    private suspend fun giveUpReservation(order: RollbackOrder) {
        if (order.reservation != null) ledger.cancel(order.reservation)
    }

    private suspend fun takeBack(order: RollbackOrder, first: First): List<StructureStep> {
        val applied = Joined.of(first.created.applied, first.removed.applied)
        val inverted = if (applied.isEmpty()) emptyList() else {
            structure.restore(applied.inverse(), StructurePass(force = true)).applied
        }
        withContext(NonCancellable) { progress.forget(order.job.id) }
        return inverted
    }

    private suspend fun itemsAndTheRest(order: RollbackOrder, first: First): RollbackResult.Done = coroutineScope {
        // Who failed to give up what it held. Known before the drops are done, unless a hull waits for one
        val failed = CompletableDeferred<Set<HolderId>>()
        val early = order.reservation != null && !order.layout.removesDropOf(order.deltas)
        val items = async {
            if (order.reservation == null) RestorationReport(emptyMap())
            else moveItems(order, first.census, failed.takeIf { early })
        }
        val rest = async {
            if (order.layout.deferred.isEmpty()) StructureReport.empty
            else writeDeferred(order.layout, if (early) failed.await() else items.await().failures.keys)
        }
        val moved = items.await()
        val removed = first.removed + rest.await()
        withContext(NonCancellable) { progress.finish(order.job, first.created.applied, removed.applied) }
        RollbackResult.Done(order.job.id, order.planned, first.created + removed, moved)
    }

    private suspend fun moveItems(
        order: RollbackOrder,
        census: EntityCensus,
        failed: CompletableDeferred<Set<HolderId>>?,
    ): RestorationReport {
        val report = material.restore(
            order.deltas, order.job.id,
            knownGone = order.planned.vanished,
            census = census,
            settled = failed,
            asOf = order.job.targetTimeMillis,
        )
        material.rewear(order.job, order.deltas, rules)
        return report
    }

    private suspend fun writeDeferred(layout: ApplyLayout, failed: Set<HolderId>): StructureReport {
        val [stuck, free] = layout.deferred.partition { heldBy(it, failed) }
        val kept = stuck.map { SkippedStep(it.at, "its contents could not be taken out, so it was left in place") }
        return StructureReport(emptyList(), kept) + structure.restore(free, layout.removing)
    }

    private fun heldBy(step: StructureStep, failed: Set<HolderId>): Boolean = failed.isNotEmpty() && when (step) {
        is StructureStep.RemoveEntity -> HolderId.Entity(step.entity) in failed
        is StructureStep.SetBlock -> rules.isEmpty(step.target) && HolderId.Block(step.at) in failed
        is StructureStep.SpawnEntity -> false
    }
}
