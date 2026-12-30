package com.tracel.platform.common.command.rollback

import com.tracel.api.result.Result
import com.tracel.api.rollback.RollbackJobId
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.button
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.timeLine
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.units.millisSince
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent

/**
 * `/tracel rollback undo`: a rollback taken back, the last one or the one named.
 */
internal class Undo(
    private val runs: RollbackRuns,
    private val desk: RollbackDesk,
    private val answers: RollbackAnswers,
    private val again: Again,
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
        runs.start(caller, undo = true) {
            val chosen = job?.let(::RollbackJobId) ?: desk.latest(caller)
                ?: return@start caller.failed("undo.failed", tr("undo.reason.nothing"), tr("undo.hint.nothing"))
            if (!confirmed) {
                (val entityTypes, val blocks) = when (val read = desk.undoPreview(caller, chosen)) {
                    is Result.Ok -> read.value
                    is Result.Error -> return@start answers.refuse(caller, read.error, "undo")
                }
                if (answers.asksToConfirm(caller, blocks) { entityTypes }) return@start
            }
            val started = System.nanoTime()
            when (val done = desk.undo(caller, chosen)) {
                is Result.Error -> answers.refuse(caller, done.error, "undo")
                is Result.Ok -> {
                    Telemetry.undo(Telemetry.finish(done.value.skipped, done.value.itemsRestored))
                    val taken = listOf(Share("undo.done.taken", done.value.changed))
                    caller.card(
                        "undo.done.title",
                        *taken.lines("undo.done.result", caller.locale),
                        timeLine(millisSince(started)),
                        *(if (again.knows(chosen)) arrayOf(Component.empty(), againButton(chosen)) else emptyArray()),
                    )
                }
            }
        }
    }
}

private fun againButton(job: RollbackJobId): Component =
    button("undo.button.again", ClickEvent.runCommand("/tracel rollback again ${job.raw}"))
