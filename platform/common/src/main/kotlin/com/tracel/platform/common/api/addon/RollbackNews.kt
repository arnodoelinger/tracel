package com.tracel.platform.common.api.addon

import com.tracel.api.addon.RollbackJob
import com.tracel.api.addon.RollbackOutcome
import com.tracel.api.rollback.RollbackJobId
import com.tracel.api.rollback.RollbackUndone
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.rollback.*
import com.tracel.engine.rollback.signals.RollbackSignals
import com.tracel.platform.common.history.ActorHolders
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Logger

/**
 * Tells addons about rollbacks: `@OnRollbackStarted`, `@OnRollbackFinished` and `@OnUndo`.
 */
public class RollbackNews(private val logger: Logger) : RollbackSignals {
    private val runs = AtomicLong()

    internal val onStarted = Rack<(RollbackJob) -> Unit>()
    internal val onFinished = Rack<(RollbackJob, RollbackOutcome) -> Unit>()
    internal val onUndo = Rack<(RollbackUndone) -> Unit>()

    override fun started(planned: Planned): Long {
        val run = runs.incrementAndGet()
        val job = job(run, planned)
        for (told in onStarted.all) logger.asking("rollback") { told(job) }
        return run
    }

    override fun finished(run: Long, planned: Planned, result: RollbackResult?, failure: Throwable?) {
        val job = job(run, planned)
        val outcome = outcome(result, failure)
        for (told in onFinished.all) logger.asking("rollback") { told(job, outcome) }
    }

    override fun undone(result: UndoResult) {
        (val job, val structure, val material) = result as? UndoResult.Done ?: return
        val undone = RollbackUndone(
            RollbackJobId(job.raw),
            structure.count,
            structure.skipped.size,
            material.fullyRestored,
        )
        for (told in onUndo.all) logger.asking("undo") { told(undone) }
    }

    private fun job(run: Long, planned: Planned) =
        RollbackJob(run, ActorHolders.actor(planned.by, CauseKind.PLAYER_ACTION), planned.taken.size)

    private fun outcome(result: RollbackResult?, failure: Throwable?): RollbackOutcome = when (result) {
        is RollbackResult.Done -> RollbackOutcome.Done(
            RollbackJobId(result.job.raw),
            result.structure.count,
            result.structure.skipped.size,
            result.structure.overwritten,
            result.material.fullyRestored,
        )
        RollbackResult.Stale -> RollbackOutcome.Refused("history moved on while it was being planned.")
        is Unreachable -> RollbackOutcome.Refused(result.reason)
        is WorldMissing -> RollbackOutcome.Refused("the world is not loaded.")
        is Blocked -> RollbackOutcome.Refused("another rollback holds some of its items.")
        null -> RollbackOutcome.Failed(failure?.message ?: failure?.javaClass?.simpleName ?: "it broke.")
    }
}
