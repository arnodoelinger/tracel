package com.tracel.platform.common.command.rollback

import com.tracel.api.result.Res
import com.tracel.api.rollback.RollbackJobId
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.timeLine
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.millisSince
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * `/tracel rollback undo`: a rollback taken back, the last one or the one named.
 */
internal class Undo(
    private val scope: CoroutineScope,
    private val desk: RollbackDesk,
    private val answers: RollbackAnswers,
) {
    val branch: Branch = command("undo") {
        run { undo(it.caller, job = null, confirmed = false) }
        word("#confirm", "undo_confirm") { run { undo(it.caller, job = null, confirmed = true) } }
        argument("job", Takes.JOB) {
            run { undo(it.caller, it.long("job"), confirmed = false) }
            word("#confirm", "undo_confirm") { run { undo(it.caller, it.long("job"), confirmed = true) } }
        }
    }

    private fun undo(caller: Caller, job: Long?, confirmed: Boolean) {
        scope.launch {
            val chosen = job?.let(::RollbackJobId) ?: desk.latest(caller)
                ?: return@launch caller.failed("undo.failed", tr("undo.reason.nothing"), tr("undo.hint.nothing"))
            if (!confirmed) {
                (val entityTypes, val blocks) = when (val read = desk.undoPreview(caller, chosen)) {
                    is Res.Ok -> read.value
                    is Res.Err -> return@launch answers.refuse(caller, read.error, "undo")
                }
                if (answers.asksToConfirm(caller, blocks) { entityTypes }) return@launch
            }
            val started = System.nanoTime()
            when (val done = desk.undo(caller, chosen)) {
                is Res.Err -> answers.refuse(caller, done.error, "undo")
                is Res.Ok -> {
                    Telemetry.undo(Telemetry.finish(done.value.skipped, done.value.itemsRestored))
                    caller.card(
                        "undo.done.title",
                        tr("undo.done.result", "changes" to done.value.changed),
                        timeLine(millisSince(started)),
                    )
                }
            }
        }
    }
}
