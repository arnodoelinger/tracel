package com.tracel.engine.rollback.composer

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.CompositeRollbackPlan
import com.tracel.model.rollback.CutShort
import com.tracel.model.rollback.JobStage
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.Recovered
import com.tracel.model.rollback.Refused
import com.tracel.model.rollback.RollbackJobRecord
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackStep
import com.tracel.model.rollback.StructurePass
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.UndoResult
import com.tracel.model.rollback.inverse
import com.tracel.model.rollback.loose
import com.tracel.model.world.ChangeSubject
import kotlinx.coroutines.launch

private const val FIRST_STEP = 0

/**
 * Brings every job the last run left in the middle to one end or the other.
 */
public suspend fun RollbackComposer.recoverTracked(): List<Recovered> {
    val [undone, others] = host.jobs.cutShort().partition { it.stage == JobStage.UNDOING || it.stage == JobStage.UNDONE }
    return (undone.sortedByDescending { it.id.raw } + others.sortedBy { it.id.raw }).map { recover(it) }
}

private suspend fun RollbackComposer.recover(cut: CutShort): Recovered {
    val whole = host.jobs.find(cut.id)
    if (whole == null) {
        forget(cut.id)
        return Recovered(cut.id, Recovered.End.TAKEN_BACK, by = null)
    }
    if (structureHalf.preflight(Joined.of(whole.create, whole.destroy)) is Refused) {
        return Recovered(cut.id, Recovered.End.WAITS, whole.by)
    }
    return when (cut.stage) {
        JobStage.UNDOING -> finishUndo(whole)
        JobStage.UNDONE -> undoAgain(withoutTouched(whole), Recovered.End.RENEWED)
        JobStage.DONE -> finishApply(whole, withoutTouched(whole), Recovered.End.RENEWED)
        JobStage.BEGUN -> takeBack(whole)
        JobStage.READY ->
            if (host.rollback.applied(cut.id, whole.plan)) finishApply(whole, whole, Recovered.End.FINISHED) else takeBack(whole)
    }
}

/**
 * [record] without what somebody changed after it: that is theirs,
 * whichever of the two the world has.
 */
private suspend fun RollbackComposer.withoutTouched(record: RollbackJobRecord): RollbackJobRecord {
    val later = host.worldLog.query(LookupFilter(since = record.executedAtMillis, limit = Int.MAX_VALUE))
        .filter { it.causedBy != null }
    if (later.isEmpty()) return record
    val entities = later.mapNotNullTo(HashSet()) { (it.subject as? ChangeSubject.Entity)?.entity }
    val cells = later.mapNotNullTo(HashSet()) { change -> change.at.takeIf { change.subject is ChangeSubject.Block } }
    fun rest(steps: List<StructureStep>) = steps.setAside(cells) { step ->
        when (step) {
            is StructureStep.SetBlock -> step.at in cells
            is StructureStep.SpawnEntity -> step.entity in entities
            is StructureStep.RemoveEntity -> step.entity in entities
        }
    }.second
    return record.copy(create = rest(record.create), destroy = rest(record.destroy))
}

private suspend fun RollbackComposer.takeBack(record: RollbackJobRecord): Recovered {
    writing(Joined.of(record.destroy.inverse(), record.create.inverse())) { steps ->
        structureHalf.restore(steps, StructurePass(force = true, driftOnly = true))
    }
    forget(record.id)
    return Recovered(record.id, Recovered.End.TAKEN_BACK, record.by)
}

private suspend fun RollbackComposer.finishApply(whole: RollbackJobRecord, record: RollbackJobRecord, end: Recovered.End): Recovered {
    val deltas = materialHalf.deltasFor(record.plan, record.target)
    val planned = Planned(
        composite = CompositeRollbackPlan(record.create, record.plan, record.destroy),
        target = record.target,
        roots = emptyList(),
        targetTimeMillis = record.targetTimeMillis,
        by = record.by,
    )
    val layout = layoutOf(planned, deltas)
    rememberHulls(record.create)
    val unsure = host.whileFrozen(deltas.keys) {
        writing(Joined.of(record.create, record.destroy)) {
            structureHalf.restore(layout.createNow, forwardPass(strict = false).copy(keepCargoFor = layout.keepCargoFor))
            val owed = materialHalf.owed(deltas)
            materialHalf.restore(owed.deltas, record.id, asOf = record.targetTimeMillis)
            val asOf = record.targetTimeMillis
            if (asOf != null && deltas.values.any { moved -> moved.keys.any(host::wears) }) {
                materialHalf.rewear(
                    plan = record.plan,
                    target = record.target,
                    job = record.id,
                    asOf = asOf,
                )
            }
            structureHalf.restore(Joined.of(layout.prompt, layout.deferred), layout.removalPass(strict = false))
            owed.unsure
        }
    }
    host.jobs.finish(whole, whole.create, whole.destroy)
    return Recovered(
        id = record.id,
        end = end,
        by = record.by,
        unsure = unsure,
    )
}

private suspend fun RollbackComposer.finishUndo(record: RollbackJobRecord): Recovered {
    if (!host.journal.isCompleted(record.id, FIRST_STEP) && record.plan.steps.isNotEmpty()) {
        val end = when (undoTracked(record.id)) {
            is UndoResult.Done, UndoResult.AlreadyUndone, UndoResult.NotFound -> Recovered.End.UNDONE
            else -> Recovered.End.WAITS
        }
        return Recovered(record.id, end, record.by)
    }
    return undoAgain(record, Recovered.End.UNDONE)
}

private suspend fun RollbackComposer.undoAgain(record: RollbackJobRecord, end: Recovered.End): Recovered {
    rememberHulls(record.destroy.inverse())
    val deltas = undoDeltas(record)
    val unsure = host.whileFrozen(deltas.keys) {
        writing(Joined.of(record.create.inverse(), record.destroy.inverse())) {
            structureHalf.restore(record.destroy.inverse(), StructurePass(force = true, driftOnly = true))
            val owed = materialHalf.owed(deltas)
            materialHalf.restore(owed.deltas, record.id, asOf = record.executedAtMillis)
            structureHalf.restore(
                record.create.inverse(),
                StructurePass(force = true, driftOnly = true, dumpHeldCargo = false),
            )
            owed.unsure
        }
    }
    host.jobs.undone(record.id)
    host.rolledBack.restore(record.id.raw)
    return Recovered(
        id = record.id,
        end = end,
        by = record.by,
        unsure = unsure,
    )
}

private fun RollbackComposer.rememberHulls(steps: List<StructureStep>) {
    for (step in steps.loose()) if (step is StructureStep.SpawnEntity) host.rememberHull(step.entity, step.at)
}

private suspend fun RollbackComposer.undoDeltas(record: RollbackJobRecord): Map<HolderId, Map<ItemKey, Long>> {
    val anew = pilesAnew(record.plan)
    val deltas = HashMap<HolderId, Map<ItemKey, Long>>()
    for ([was, moved] in materialHalf.deltasFor(record.plan, record.target)) {
        deltas.merge(anew[was] ?: was, moved.mapValues { -it.value }) { one, other ->
            (one.keys + other.keys).associateWith { (one[it] ?: 0L) + (other[it] ?: 0L) }
        }
    }
    return deltas
}

private suspend fun RollbackComposer.pilesAnew(plan: RollbackPlan): Map<HolderId, HolderId> {
    val anew = HashMap<HolderId, HolderId>()
    suspend fun look(was: HolderId, lot: LotId) {
        if (was !is HolderId.ItemEntity) return
        val now = host.ledger.currentHolderOf(lot)
        if (now is HolderId.ItemEntity && now != was) anew[was] = now
    }
    for (step in plan.steps) when (step) {
        is RollbackStep.Take -> look(step.holder, step.lotId)
        is RollbackStep.TakeRun -> look(step.holder, step.lotAt(0))
        is RollbackStep.Unmake -> for ((lotId, holder) in step.outputs) look(holder, lotId)
        is RollbackStep.Mint, is RollbackStep.Debt -> Unit
    }
    return anew
}

private suspend fun <T> RollbackComposer.writing(steps: List<StructureStep>, work: suspend (List<StructureStep>) -> T): T {
    val result = structureHalf.holdingFluids(steps) { work(steps) }
    host.scope.launch { structureHalf.settleFluids(steps) }
    wakeLater(steps)
    return result
}
