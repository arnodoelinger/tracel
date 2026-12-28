package com.tracel.platform.common.command.rollback

import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * The rollbacks and undos commands have started, and `/tracel rollback cancel`,
 * which calls them off.
 */
internal class RollbackRuns(private val scope: CoroutineScope) {
    private val runs = ConcurrentHashMap.newKeySet<Run>()

    val cancel: Branch = command("cancel") { run { cancel(it.caller) } }

    private class Run(val caller: Caller, undo: Boolean, val tracker: RollbackTracker, val job: Job) {
        val cancelled = if (undo) "rollback.cancel.undone" else "rollback.cancel.done"
    }

    /**
     * Runs [work], with a bar that shows [caller] how far it is.
     */
    fun start(caller: Caller, undo: Boolean, asked: String = "", work: suspend () -> Unit) {
        val tracker = RollbackTracker(listOf(caller.name, asked).filter(String::isNotEmpty).joinToString(", "))
        val job = scope.launch(tracker, CoroutineStart.LAZY) {
            val bar = scope.launch { caller.watch(tracker, undo) }
            try {
                work()
            } finally {
                bar.cancel()
            }
        }
        val run = Run(caller, undo, tracker, job)
        runs += run
        val _ = job.invokeOnCompletion { runs -= run }
        val _ = job.start()
    }

    private fun cancel(caller: Caller) {
        val found = runs.filter { caller.uuid == null || it.caller.uuid == caller.uuid }
        val off = found.filter { it.tracker.callOff() }
        for (run in off) {
            run.job.cancel()
            if (run.caller.uuid != caller.uuid) run.caller.send(run.cancelled)
        }
        when {
            off.isNotEmpty() -> caller.send(off.first().cancelled)
            found.isEmpty() -> caller.send("rollback.cancel.nothing")
            else -> caller.failed("rollback.cancel.failed", tr("rollback.cancel.late"), tr("rollback.cancel.hint"))
        }
    }
}
