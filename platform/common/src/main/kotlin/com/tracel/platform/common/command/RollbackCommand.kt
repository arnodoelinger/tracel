package com.tracel.platform.common.command

import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.RecordKind
import com.tracel.api.result.Result
import com.tracel.api.rollback.ConflictPolicy
import com.tracel.api.rollback.RollbackApplied
import com.tracel.api.rollback.RollbackError
import com.tracel.api.rollback.RollbackPlan
import com.tracel.engine.rollback.composer.planning.FULL_FLUSH_SECONDS
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.platform.common.command.flag.ActionFilter
import com.tracel.platform.common.command.flag.Asked
import com.tracel.platform.common.command.flag.FlagProfile
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.flag.changes
import com.tracel.platform.common.command.flag.lists
import com.tracel.platform.common.command.flag.query
import com.tracel.platform.common.command.flag.suggestFlags
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.preset.parse
import com.tracel.platform.common.command.rollback.Again
import com.tracel.platform.common.command.rollback.LONG_PLANNING_MILLIS
import com.tracel.platform.common.command.rollback.RollbackAnswers
import com.tracel.platform.common.command.rollback.RollbackDesk
import com.tracel.platform.common.command.rollback.RollbackLimits
import com.tracel.platform.common.command.rollback.RollbackRuns
import com.tracel.platform.common.command.rollback.Undo
import com.tracel.platform.common.command.rollback.lines
import com.tracel.platform.common.command.rollback.sharesOf
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.asReason
import com.tracel.platform.common.util.text.badFlags
import com.tracel.platform.common.util.text.button
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.confirmHint
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.info
import com.tracel.platform.common.util.text.needed
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.timeLine
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.usage
import com.tracel.platform.common.util.units.millisSince
import com.tracel.platform.common.util.units.seconds
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent

private const val NOW_SLACK_MILLIS = 1_000L
private const val SHOWN_SECONDS = 10

/**
 * `/tracel rollback`: what the flags find, put back as it was.
 *
 * [nothing] is what to try when there is nothing to be done.
 */
public class RollbackCommand(
    private val scope: CoroutineScope,
    private val desk: RollbackDesk,
    limits: () -> RollbackLimits,
    private val presets: PresetStore,
    private val server: GameServer,
    nothing: () -> Component,
) {
    private val answers = RollbackAnswers(desk, limits, nothing)
    private val runs = RollbackRuns(scope)
    private val again = Again(nothing, ::start)

    public val branch: Branch = command("rollback", Permission.ROLLBACK) {
        run { it.caller.usage("rollback") }
        argument("flags", Takes.THE_REST, { caller, typed -> suggestFlags(FlagProfile.ROLLBACK, typed, server.lists(caller, presets)) }) {
            run {
                val words = it.words("flags")
                rollback(it.caller, presets.parse(words, it.caller, server.flags).copy(command = words.joinToString(" ")))
            }
        }
        this += runs.cancel
        this += Undo(runs, desk, answers, again).branch
        this += again.branch
    }

    private fun rollback(caller: Caller, parsed: ParsedLookupArgs) {
        val asked = server.changes(caller, parsed, worldgen = true)
        val reasons = when {
            parsed.errors.isNotEmpty() -> parsed.errors
            parsed.structureOnly && parsed.materialOnly -> listOf(tr("rollback.reason.opposites"))
            asked is Asked.Refused -> asked.reasons
            asked is Asked.Ready && parsed.worldgen && !asked.query.isWhole() -> listOf(tr("rollback.worldgen.whole"))
            else -> emptyList()
        }
        if (asked !is Asked.Ready || reasons.isNotEmpty()) {
            return caller.badFlags("rollback.failed", reasons.asReason(), "rollback")
        }
        if (parsed.worldgen && !parsed.confirmed && !parsed.preview) {
            return caller.needed(tr("rollback.worldgen.confirm"), confirmHint())
        }
        Telemetry.flags(Telemetry.ROLLBACK_FLAGS, parsed)
        if (!parsed.preview) Telemetry.rollbackReach(parsed)
        start(caller, parsed, asked)
    }

    private fun start(caller: Caller, parsed: ParsedLookupArgs, asked: Asked.Ready) {
        val now = Instant.now()
        runs.start(caller, undo = false, parsed.command) {
            if (parsed.confirmed || parsed.preview) rollback(caller, parsed, asked, now)
            else answers.askingEarly(caller) { rollback(caller, parsed, asked, now) }
        }
    }

    private suspend fun rollback(caller: Caller, parsed: ParsedLookupArgs, asked: Asked.Ready, now: Instant) {
        val tracker = RollbackTracker.here()
        val query = asked.query
        val halves = halvesOf(parsed, asked.actions)
        val upToNow = query.until?.isAfter(now.minusMillis(NOW_SLACK_MILLIS)) == true
        var started: Long
        var approved: Long? = null
        val done = desk.rollback(caller, query) {
            started = System.nanoTime()
            until = if (upToNow) Instant.now() else query.until
            how {
                conflicts = if (parsed.strict) ConflictPolicy.SKIP else ConflictPolicy.OVERWRITE
                mint = true
                manyEntities = parsed.confirmed
                beyondHistory = parsed.worldgen
            }
            preview { plan ->
                if (approved != null) return@preview true
                if (parsed.worldgen && plan.beyondHistory == null) return@preview false
                planned(caller, parsed, plan, millisSince(started))
                approved = System.nanoTime()
                !parsed.preview && (plan.isEmpty || (parsed.confirmed || !answers.asksToConfirm(caller, plan.blocks, tracker) { plan.entityTypes }))
            }
        }
        when (done) {
            is Result.Ok -> {
                val took = approved?.let(::millisSince) ?: 0
                Telemetry.rollbackDone(done.value, took)
                val same = if (parsed.worldgen) query else query.copy(until = query.until ?: now)
                again.remember(done.value.job, parsed, Asked.Ready(same, asked.actions, asked.center))
                report(caller, done.value, took)
            }

            is Result.Error -> when (val error = done.error) {
                is RollbackError.Declined -> when {
                    parsed.worldgen && error.plan.beyondHistory == null ->
                        caller.failed("rollback.failed", tr("rollback.worldgen.unknown"), tr("rollback.worldgen.hint"))

                    parsed.preview -> show(caller, error.plan, halves)
                }
                RollbackError.NothingToDo -> {
                    Telemetry.rollback("nothing to do")
                    caller.send("rollback.nothing", "halves" to halves)
                }

                else -> answers.refuse(caller, error, "rollback", planning = approved == null)
            }
        }
    }

    private fun planned(caller: Caller, parsed: ParsedLookupArgs, plan: RollbackPlan, tookMillis: Long) {
        if (caller.uuid == null && tookMillis >= LONG_PLANNING_MILLIS && !parsed.preview) {
            caller.send("rollback.planned", "count" to plan.blocks, "seconds" to seconds(tookMillis))
        }
        if (plan.imported > 0) caller.send("rollback.imported", "count" to plan.imported)
        if (!plan.complete) caller.send("rollback.not_flushed", "seconds" to FULL_FLUSH_SECONDS)
    }

    private fun show(caller: Caller, plan: RollbackPlan, halves: Component) {
        val shown = desk.show(caller, plan.blockChanges, SHOWN_SECONDS)
        if (plan.isEmpty) caller.send("rollback.nothing", "halves" to halves)
        else caller.card(
            "rollback.preview.title",
            info(tr("rollback.preview.ghost", "count" to shown, "seconds" to SHOWN_SECONDS)).takeIf { shown > 0 },
            *sharesOf(plan.restores, plan.removals, plan.balance, plan.foreign).lines("rollback.preview.would", caller.locale),
        )
        scope.launch { plan.warm() }
    }

    private fun report(caller: Caller, done: RollbackApplied, tookMillis: Long) {
        val shares = sharesOf(done.restored, done.removed, done.balance, done.foreign)
        if (shares.isEmpty()) return caller.card("rollback.done.title", tr("rollback.done.nothing"))
        caller.card(
            "rollback.done.title",
            *shares.lines("rollback.done.result", caller.locale),
            timeLine(tookMillis),
            Component.empty(),
            button("rollback.button.undo", ClickEvent.runCommand("/tracel rollback undo ${done.job.raw} #confirm")),
        )
    }
}

private fun HistoryQuery.isWhole(): Boolean =
    since == Instant.EPOCH && until == null && RecordKind.BLOCK in what.kinds &&
            what.copy(kinds = emptySet()) == ParsedLookupArgs().query(natural = true).what.copy(kinds = emptySet())

private fun halvesOf(parsed: ParsedLookupArgs, actions: ActionFilter): Component {
    val blocks = !parsed.materialOnly && actions.structural
    val items = !parsed.structureOnly && actions.material && parsed.entities.isEmpty() && parsed.text == null
    val key = when {
        blocks && items -> "both"
        blocks -> "blocks"
        items -> "items"
        else -> "neither"
    }
    return tr("rollback.halves.$key")
}
