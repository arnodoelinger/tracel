package com.tracel.engine.rollback.composer

import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.EntityCensus
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.Reservation
import com.tracel.model.rollback.RestorationReport
import com.tracel.model.rollback.RollbackJobRecord
import com.tracel.model.rollback.RollbackOutcome
import com.tracel.model.rollback.SkippedStep
import com.tracel.model.rollback.StructurePass
import com.tracel.model.rollback.StructureReport
import com.tracel.model.rollback.StructureStep
import com.tracel.platform.common.failure.attempt
import kotlinx.coroutines.*

/**
 * What the first wait left behind.
 */
public class FirstWait(
    public val outcome: RollbackOutcome?,
    public val created: StructureReport,
    public val destroyedPrompt: StructureReport,
    public val census: Deferred<EntityCensus>,
    public val ledgerFailure: Throwable?,
)

/**
 * First wait: ledger, un-contested creates, and prompt destroys run together.
 */
public suspend fun RollbackComposer.ledgerAndStructure(
    planned: Planned,
    strict: Boolean,
    deltas: Map<HolderId, Map<ItemKey, Long>>,
    layout: ApplyLayout,
    reservation: Reservation?,
    record: RollbackJobRecord,
): FirstWait {
    var outcome: RollbackOutcome? = null
    val created: StructureReport
    val destroyedPrompt: StructureReport
    val census: Deferred<EntityCensus>
    var ledgerFailure: Throwable? = null
    coroutineScope {
        // The books move only once the job is on disk
        val ledger = async {
            // A thrown async cancels the scope before inverse-restore can run
            attempt {
                try {
                    writeDown(record, planned)
                } catch (failure: Throwable) {
                    if (reservation is Reservation.Granted) withContext(NonCancellable) { host.rollback.cancel(reservation) }
                    throw failure
                }
                if (reservation is Reservation.Granted) {
                    host.rollback.apply(reservation, planned.target, recordsOwnJob = false)
                } else null
            }
        }
        val blocks = async {
            structureHalf.restore(
                layout.createNow,
                forwardPass(strict).copy(keepCargoFor = layout.keepCargoFor),
            )
        }

        // locate() skips respawning UUIDs; census-vs-spawn would mark the frame missing
        census = async { materialHalf.locate(deltas, layout.respawning) }
        val gone = async { structureHalf.restore(layout.prompt, layout.removalPass(strict)) }
        created = blocks.await()
        destroyedPrompt = gone.await()
        ledger.await().fold({ outcome = it }, { ledgerFailure = it })
    }
    return FirstWait(outcome, created, destroyedPrompt, census, ledgerFailure)
}

/**
 * What the material wait left behind: the contested destroy and what moved.
 */
public class MaterialWait(public val extra: StructureReport, public val material: RestorationReport)

/**
 * Items after the ledger, contested destroy after the cargo it waits on, the job record last.
 */
public suspend fun RollbackComposer.materialAndContested(
    planned: Planned,
    strict: Boolean,
    deltas: Map<HolderId, Map<ItemKey, Long>>,
    layout: ApplyLayout,
    record: RollbackJobRecord,
    first: FirstWait,
): MaterialWait {
    val composite = planned.composite
    var material = RestorationReport(emptyMap())

    // Material after ledger
    val groundGoing = deltas.keys.filterIsInstance<HolderId.ItemEntity>().mapTo(HashSet()) { it.uuid }
    val early = layout.entityDestroy.none { (it as StructureStep.RemoveEntity).entity in groundGoing }

    val contestedReport = coroutineScope {
        val settled = CompletableDeferred<Set<HolderId>>()
        val items = if (first.outcome !is RollbackOutcome.Applied) null else async {
            materialHalf.restore(
                deltas, record.id,
                knownGone = planned.vanished,
                census = first.census.await(),
                settled = if (early) settled else null,
                asOf = planned.targetTimeMillis,
            ).also {
                val asOf = planned.targetTimeMillis
                val tools = deltas.values.any { moved -> moved.keys.any(host::wears) }
                if (asOf != null && tools) materialHalf.rewear(
                    plan = composite.material,
                    target = planned.target,
                    job = record.id,
                    asOf = asOf
                )
            }
        }
        val removing = if (layout.deferred.isEmpty()) null else async {
            val failed = if (early && items != null) settled.await() else items?.await()?.failures?.keys.orEmpty()
            val [stuck, removable] = layout.deferred.partition { cargoHolderIn(it, failed) }
            val kept = StructureReport(
                emptyList(),
                stuck.map { SkippedStep(it.at, "its contents could not be taken out, so it was left in place") })
            kept + structureHalf.restore(removable, layout.removalPass(strict))
        }
        material = items?.await() ?: material

        val extra = removing?.await() ?: StructureReport.empty
        val allDestroyed = first.destroyedPrompt + extra
        withContext(NonCancellable) {
            host.jobs.finish(record, first.created.applied, allDestroyed.applied)
        }
        extra
    }
    return MaterialWait(contestedReport, material)
}

// Forward: un-ledgered cargo in a container is real; refuse, and don't dump
internal fun forwardPass(strict: Boolean): StructurePass =
    StructurePass(
        force = !strict,
        dumpHeldCargo = false,
        driftOnly = true
    )

internal fun ApplyLayout.removalPass(strict: Boolean): StructurePass =
    forwardPass(strict).copy(ledgerCargoFor = ledgerCargoFor, ledgerHeldBy = ledgerHeldBy)

private suspend fun RollbackComposer.writeDown(record: RollbackJobRecord, planned: Planned) {
    host.jobs.begin(record)
    host.rolledBack.mark(record.id.raw, planned.taken, System.currentTimeMillis())
    host.jobs.ready(record.id)
}

private fun RollbackComposer.cargoHolderIn(step: StructureStep, failed: Set<HolderId>): Boolean = failed.isNotEmpty() && when (step) {
    is StructureStep.RemoveEntity -> HolderId.Entity(step.entity) in failed
    is StructureStep.SetBlock -> host.isAirLike(step.target) && HolderId.Block(step.at.world, step.at.x, step.at.y, step.at.z) in failed
    else -> false
}
