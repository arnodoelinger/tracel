package com.tracel.platform.paper.services.startup

import com.tracel.model.rollback.Recovered
import com.tracel.platform.paper.services.TracelServices
import kotlinx.coroutines.withContext

private const val MOST_NAMED = 20

/**
 * Finishes the rollbacks and undos the last run left in the middle.
 */
internal suspend fun TracelServices.recoverJobs() {
    withContext(schedulers.global) {}
    if (!restoring.composite.claimGate()) return
    try {
        for (job in restoring.composite.recover()) tell(job)
    } finally {
        restoring.composite.releaseGate()
    }
}

private fun TracelServices.tell(job: Recovered) {
    val what = when (job.end) {
        Recovered.End.FINISHED -> "Finished rollback ${job.id.raw}, which the last shutdown cut short."
        Recovered.End.UNDONE -> "Finished undoing rollback ${job.id.raw}, which the last shutdown cut short."
        Recovered.End.TAKEN_BACK ->
            "Rollback ${job.id.raw} was cut short before it got going. What it had changed was put back; run it again."

        Recovered.End.RENEWED ->
            "The server went down before it saved the world after rollback ${job.id.raw} or its undo. It was done over."

        Recovered.End.WAITS -> "Rollback ${job.id.raw} was cut short, and its world is not loaded. It is tried again on the next start."
    }
    plugin.logger.warning(what)
    if (job.unsure.isNotEmpty()) plugin.logger.warning(
        "Check these by hand, the crash may have left them with too much or too little: " +
                job.unsure.joinToString(limit = MOST_NAMED),
    )
}
