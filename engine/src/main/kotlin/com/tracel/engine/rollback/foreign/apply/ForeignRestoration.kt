package com.tracel.engine.rollback.foreign.apply

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.ForeignStep
import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackResult
import com.tracel.engine.model.rollback.UndoResult
import com.tracel.engine.model.rollback.Unreachable
import com.tracel.engine.rollback.RollbackFeature
import com.tracel.engine.rollback.foreign.ForeignSteps
import com.tracel.engine.rollback.foreign.ForeignWorld
import com.tracel.engine.rollback.job.RolledRecords
import kotlinx.coroutines.CoroutineScope

/**
 * [inner], with addon records that live outside the world taken back alongside it.
 *
 * Plans pick up the reversible addon events the filter reaches; their sequence numbers
 * join what the job takes, so the job's rolled-back marks cover them and its undo
 * clears them. Telling the addons is left to the reconciler, after the world part is written:
 * if `Tracel` dies in between, it tells them on the way back up.
 *
 * Also where an item name a lens knows becomes the item keys it stands for, so every rollback,
 * command or API, sees custom items the same way.
 */
public class ForeignRestoration(
    private val world: ForeignWorld,
    private val steps: ForeignSteps,
    private val rolledRecords: RolledRecords,
    scope: CoroutineScope,
    private val inner: RollbackFeature,
) : RollbackFeature by inner {
    private val reconciler = ForeignReconciler(
        takenOf = rolledRecords::of,
        ofKind = steps::ofKind,
        told = steps::told,
        scope = scope,
        tell = world::tell,
    )

    override suspend fun plan(filter: LookupFilter, structure: Boolean, material: Boolean): Planned {
        val lensed = world.lens(filter)
        val planned = inner.plan(lensed, structure, material)
        if (!material || !lensed.reachesEvents()) return planned
        val reversible = reversibleIn(lensed)
        if (reversible.isEmpty()) return planned
        for (step in reversible) planned.taken += step.seq
        return planned.copy(foreign = reversible)
    }

    override suspend fun apply(planned: Planned, strict: Boolean): RollbackResult {
        if (planned.foreign.isEmpty()) return inner.apply(planned, strict)
        orphanOf(planned.foreign)?.let { return it }
        steps.stage(planned.foreign)
        val result = inner.apply(planned, strict)
        if (result is RollbackResult.Done) {
            val seqs = LongArray(planned.foreign.size) { planned.foreign[it].seq }
            steps.bind(result.job.raw, seqs)
            reconciler.reconcile(steps.ofJob(result.job.raw))
        }
        return result
    }

    override suspend fun undo(job: RollbackJobId): UndoResult {
        val taken = steps.ofJob(job.raw)
        orphanOf(taken)?.let { return it }
        val result = inner.undo(job)
        if (result is UndoResult.Done && taken.isNotEmpty()) reconciler.reconcile(steps.ofJob(job.raw))
        return result
    }

    private fun orphanOf(steps: List<ForeignStep>): Unreachable? {
        val orphan = steps.firstOrNull { !world.isInstalled(it.kind) } ?: return null
        return Unreachable(HolderId.Custom(orphan.kind, ""), "the addon that takes back ${orphan.kind} is not installed.")
    }

    private suspend fun reversibleIn(filter: LookupFilter): List<ForeignStep> {
        val found = world.reversibleIn(filter.copy(limit = Int.MAX_VALUE, offset = 0))
        if (found.isEmpty()) return found
        val held = rolledRecords.of(found.map { it.seq })
        return found.filter { it.seq !in held }
    }

    private fun LookupFilter.reachesEvents(): Boolean =
        actions.isEmpty() && materials.isEmpty() && match == null && itemKeys.isEmpty() && blockMaterials.isEmpty() && entity == null && entityTypes.isEmpty()
}
