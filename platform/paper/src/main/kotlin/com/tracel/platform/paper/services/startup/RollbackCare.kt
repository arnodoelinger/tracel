package com.tracel.platform.paper.services.startup

import com.tracel.engine.rollback.RollbackGenius
import com.tracel.engine.rollback.lease.Leases
import com.tracel.model.rollback.Recovered
import com.tracel.platform.common.failure.attempt
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.common.scheduler.TracelSchedulers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bukkit.plugin.Plugin
import java.util.logging.Level
import kotlin.time.Duration.Companion.seconds

private const val MOST_NAMED = 20
private val LASTS = 6.seconds
private val LOOKS_EVERY = 10.seconds

/**
 * What rollbacks need around a restart: at the start the ones cut short are finished, at the end the
 * ones done are noted as saved with the world.
 */
internal class RollbackCare(
    private val plugin: Plugin,
    private val scope: CoroutineScope,
    private val schedulers: TracelSchedulers,
    private val leases: Leases,
    private val rollbacks: RollbackGenius,
) : Part {
    val recovered: Deferred<List<Recovered>> = scope.async(start = CoroutineStart.LAZY) {
        freeLots()
        recover()
    }

    override fun start() {
        scope.launch {
            val _ = recovered.await()
            rehearse()
        }
    }

    override suspend fun stop() = rollbacks.worldSaved(last = true)

    private suspend fun freeLots() {
        val freed = leases.reapAbandoned(System.currentTimeMillis(), 0L)
        if (freed.isEmpty()) return
        plugin.logger.warning("Released the lot leases of ${freed.size} rollbacks that did not finish before shutdown: ${freed.joinToString { it.raw.toString() }}.")
    }

    private suspend fun recover(): List<Recovered> {
        withContext(schedulers.global) {}
        if (!rollbacks.claimGate()) return emptyList()
        return try {
            rollbacks.recover().onEach(::tell)
        } finally {
            rollbacks.releaseGate()
        }
    }

    private suspend fun rehearse() {
        while (true) {
            delay(LOOKS_EVERY)
            if (rollbacks.isRunning) continue
            val done = attempt { rollbacks.rehearse(LASTS) }.getOrElse { failure ->
                plugin.logger.log(Level.FINE, "Could not warm rollbacks up.", failure)
                return
            }
            if (done) return
        }
    }

    private fun tell(job: Recovered) {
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
}
