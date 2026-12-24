package com.tracel.engine.rollback.composer.undo

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.SkippedStep
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.UndoStep
import com.tracel.engine.model.rollback.inverse
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.model.rollback.noiseMints
import com.tracel.engine.model.rollback.placedHolder
import com.tracel.engine.rollback.ledger.undo.UndoSteps
import com.tracel.engine.rollback.material.Cargo
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.structure.places
import com.tracel.engine.rollback.structure.setAside
import com.tracel.engine.rollback.world.Rules
import java.util.UUID

/**
 * What an undo does to the world, and what it leaves alone: [left].
 */
internal class UndoPlan(
    val putBack: List<StructureStep>,
    val takeAway: List<StructureStep>,
    val deltas: Deltas,
    val left: List<SkippedStep>,
) {
    val steps: List<StructureStep> = Joined.of(putBack, takeAway)

    /**
     * Where the hulls it takes away stood: a drop that lay there before comes back in that place.
     */
    fun hullPlaces(): Map<UUID, HolderId> = takeAway.loose().filterIsInstance<StructureStep.RemoveEntity>()
        .associate { it.entity to HolderId.Block(it.at) }
}

/**
 * Turns a job around, short of the steps that would destroy items or copy them.
 */
internal class UndoPlanner(
    private val ledger: LotLedger,
    private val material: Materials,
    private val cargo: Cargo,
    private val rules: Rules,
) {
    suspend fun plan(job: RollbackJobRecord): UndoPlan {
        val steps = UndoSteps(ledger).plan(job)
        val noise = job.plan.noiseMints()
        val deltas = material.deltasForUndo(steps, noise)
        // As the ledger will count it: folded noise mints leave it too, not only the world
        val booked = if (noise.isEmpty()) deltas else material.deltasForUndo(steps, emptySet())
        val [staying, takeAway] = splitFull(job.create.inverse(), booked)
        val [itemless, putBack] = splitItemless(job, steps)
        return UndoPlan(
            putBack = putBack,
            takeAway = takeAway,
            deltas = deltas,
            left = itemless.map {
                SkippedStep(it.at, "its item is no longer where the rollback left it, so it was not brought back.")
            } + staying.map {
                SkippedStep(it.at, "it holds items that were put in after the rollback, so it stays where it is.")
            },
        )
    }

    private suspend fun splitFull(
        created: List<StructureStep>,
        booked: Deltas,
    ): Pair<List<StructureStep>, List<StructureStep>> {
        val full = cargo.leftIn(created, booked)
        if (full.isEmpty()) return emptyList<StructureStep>() to created
        return created.setAside(full.places()) { cargo.placedName(it) in full }
    }

    private fun splitItemless(
        job: RollbackJobRecord,
        steps: List<UndoStep>,
    ): Pair<List<StructureStep>, List<StructureStep>> {
        val itemBack = steps.mapNotNullTo(HashSet()) { (it as? UndoStep.Return)?.to }
        val booked = job.plan.holders
        return job.destroy.inverse().setAside(booked.places()) { step ->
            val placed = step.placedHolder()
            placed in booked && placed !in itemBack && comesWithItem(step)
        }
    }

    // A removal, or a block going back as air, has no item to be a copy of
    private fun comesWithItem(step: StructureStep): Boolean = when (step) {
        is StructureStep.SetBlock -> !rules.isEmpty(step.target)
        is StructureStep.SpawnEntity -> true
        is StructureStep.RemoveEntity -> false
    }
}
