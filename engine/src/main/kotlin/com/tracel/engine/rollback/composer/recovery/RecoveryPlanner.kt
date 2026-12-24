package com.tracel.engine.rollback.composer.recovery

import com.tracel.engine.model.rollback.CompositeRollbackPlan
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.inverse
import com.tracel.engine.rollback.approval.Order
import com.tracel.engine.rollback.composer.apply.Layouts
import com.tracel.engine.rollback.composer.history.TouchedSince
import com.tracel.engine.rollback.job.RollbackStatus
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.structure.structure

/**
 * Steps written in one go.
 */
internal class Pass(val steps: List<StructureStep>, val how: StructurePass)

/**
 * A [job] a crash cut short, how far it had really got, and what is left to write:
 * [before] the items move, and [after].
 */
internal class RecoveryOrder(
    val job: RollbackJobRecord,
    val status: RollbackStatus,
    val before: Pass,
    val after: Pass,
    override val steps: List<StructureStep>,
    override val deltas: Deltas = emptyMap(),
    override val hulls: List<StructureStep> = emptyList(),
) : Order

/**
 * Works out how to bring the world in line with the ledger.
 */
internal class RecoveryPlanner(
    private val material: Materials,
    private val layouts: Layouts,
    private val items: RecoveryItems,
    private val touched: TouchedSince,
) {
    suspend fun plan(job: RollbackJobRecord, status: RollbackStatus): RecoveryOrder {
        // Once it was over, people went on playing, and what they changed since is theirs
        (val create, val destroy) = if (status.isOver) touched.leftOutOf(job) else job
        return when (status) {
            RollbackStatus.BEGUN -> blocksBack(job)
            RollbackStatus.READY, RollbackStatus.DONE -> rollbackAgain(job, status, create, destroy)
            RollbackStatus.UNDOING, RollbackStatus.UNDONE -> undoAgain(job, status, create, destroy)
        }
    }

    // The ledger never moved, so there are no items to think of
    private fun blocksBack(job: RollbackJobRecord): RecoveryOrder {
        val steps = Joined.of(job.destroy.inverse(), job.create.inverse())
        val how = StructurePass(driftOnly = true)
        return RecoveryOrder(
            job = job,
            status = RollbackStatus.BEGUN,
            before = Pass(steps, how),
            after = Pass(emptyList(), how),
            steps = steps,
        )
    }

    private suspend fun rollbackAgain(
        job: RollbackJobRecord,
        status: RollbackStatus,
        create: List<StructureStep>,
        destroy: List<StructureStep>,
    ): RecoveryOrder {
        val deltas = material.deltasFor(job.plan, job.target)
        val composite = CompositeRollbackPlan(create, job.plan, destroy)
        val layout = layouts.of(composite, deltas, strict = false)
        return RecoveryOrder(
            job = job,
            status = status,
            before = Pass(layout.createNow, layout.creating),
            after = Pass(Joined.of(layout.prompt, layout.deferred), layout.removing),
            steps = composite.structure(),
            deltas = deltas,
            hulls = create,
        )
    }

    private suspend fun undoAgain(
        job: RollbackJobRecord,
        status: RollbackStatus,
        create: List<StructureStep>,
        destroy: List<StructureStep>,
    ): RecoveryOrder {
        val putBack = destroy.inverse()
        val takeAway = create.inverse()
        return RecoveryOrder(
            job = job,
            status = status,
            before = Pass(putBack, StructurePass(driftOnly = true)),
            after = Pass(takeAway, StructurePass(driftOnly = true, dumpHeldCargo = false)),
            steps = Joined.of(takeAway, putBack),
            deltas = items.of(job),
            hulls = putBack,
        )
    }
}
