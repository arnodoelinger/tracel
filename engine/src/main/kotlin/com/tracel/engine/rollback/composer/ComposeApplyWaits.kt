package com.tracel.engine.rollback.composer

import com.tracel.engine.rollback.job.Reservation
import com.tracel.engine.rollback.job.RollbackOutcome
import com.tracel.engine.rollback.job.record.RollbackJobRecord
import com.tracel.engine.rollback.structure.StructureStep
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.RollbackJobId
import com.tracel.engine.rollback.material.census.EntityCensus
import com.tracel.engine.rollback.result.outcome.Planned
import com.tracel.engine.rollback.result.report.RestorationReport
import com.tracel.engine.rollback.result.report.SkippedStep
import com.tracel.engine.rollback.result.report.StructureReport
import com.tracel.engine.rollback.structure.StructurePass
import com.tracel.platform.failure.attempt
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
): FirstWait {
    var outcome: RollbackOutcome? = null
    val created: StructureReport
    val destroyedPrompt: StructureReport
    val census: Deferred<EntityCensus>
    var ledgerFailure: Throwable? = null
    coroutineScope {
        val ledger = if (reservation !is Reservation.Granted) null else async {
            // A thrown async cancels the scope before inverse-restore can run
            attempt {
                host.rollback.apply(reservation, planned.target, recordsOwnJob = false)
            }
        }
        val blocks = async {
            structureHalf.restore(
                layout.createNow,
                // Forward: un-ledgered cargo in a container is real; refuse, and don't dump
                StructurePass(
                    force = !strict,
                    dumpHeldCargo = false,
                    driftOnly = true,
                    keepCargoFor = layout.keepCargoFor,
                ),
            )
        }

        // locate() skips respawning UUIDs; census-vs-spawn would mark the frame missing
        census = async { materialHalf.locate(deltas, layout.respawning) }
        val gone = async {
            structureHalf.restore(
                layout.prompt,
                StructurePass(
                    force = !strict,
                    dumpHeldCargo = false,
                    driftOnly = true,
                    ledgerCargoFor = layout.ledgerCargoFor,
                    ledgerHeldBy = layout.ledgerHeldBy,
                ),
            )
        }
        created = blocks.await()
        destroyedPrompt = gone.await()
        ledger?.await()?.fold({ outcome = it }, { ledgerFailure = it })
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
    job: RollbackJobId,
    startedAtMillis: Long,
    first: FirstWait,
): MaterialWait {
    val composite = planned.composite
    var material = RestorationReport(emptyMap())

    // Material after ledger
    val groundGoing = deltas.keys.filterIsInstance<HolderId.ItemEntity>().mapTo(HashSet()) { it.uuid }
    val early = layout.entityDestroy.none { (it as StructureStep.RemoveEntity).entity in groundGoing }

    val contestedReport = coroutineScope {
        val saving = async {
            withContext(NonCancellable) {
                host.jobs.begin(
                    RollbackJobRecord(
                        job,
                        composite.material,
                        planned.target,
                        first.created.applied,
                        targetTimeMillis = planned.targetTimeMillis,
                        executedAtMillis = startedAtMillis,
                        by = planned.by,
                    )
                )
            }
        }
        val settled = CompletableDeferred<Set<HolderId>>()
        val items = if (first.outcome !is RollbackOutcome.Applied) null else async {
            materialHalf.restore(
                deltas, job,
                knownGone = planned.vanished,
                census = first.census.await(),
                settled = if (early) settled else null,
                asOf = planned.targetTimeMillis,
            ).also {
                val asOf = planned.targetTimeMillis
                val tools = deltas.values.any { moved -> moved.keys.any(host::wears) }
                if (asOf != null && tools) materialHalf.rewear(
                    composite.material,
                    planned.target,
                    job,
                    asOf
                )
            }
        }
        val removing = if (layout.deferred.isEmpty()) null else async {
            val failed = if (early && items != null) settled.await() else items?.await()?.failures?.keys.orEmpty()
            val [stuck, removable] = layout.deferred.partition { cargoHolderIn(it, failed) }
            val kept = StructureReport(
                emptyList(),
                stuck.map { SkippedStep(it.at, "its contents could not be taken out, so it was left in place") })
            kept + structureHalf.restore(
                removable,
                StructurePass(
                    force = !strict,
                    dumpHeldCargo = false,
                    driftOnly = true,
                    ledgerCargoFor = layout.ledgerCargoFor,
                    ledgerHeldBy = layout.ledgerHeldBy,
                ),
            )
        }
        material = items?.await() ?: material

        val extra = removing?.await() ?: StructureReport.empty
        val allDestroyed = first.destroyedPrompt + extra
        withContext(NonCancellable) {
            host.jobs.finish(saving.await(), allDestroyed.applied)
        }
        extra
    }
    return MaterialWait(contestedReport, material)
}

private fun RollbackComposer.cargoHolderIn(step: StructureStep, failed: Set<HolderId>): Boolean = failed.isNotEmpty() && when (step) {
    is StructureStep.RemoveEntity -> HolderId.Entity(step.entity) in failed
    is StructureStep.SetBlock -> host.isAirLike(step.target) && HolderId.Block(step.at.world, step.at.x, step.at.y, step.at.z) in failed
    else -> false
}
