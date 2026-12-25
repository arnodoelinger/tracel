package com.tracel.platform.common.command

import com.tracel.api.result.Res
import com.tracel.api.rollback.ConflictPolicy
import com.tracel.api.rollback.ItemBalance
import com.tracel.api.rollback.RollbackApplied
import com.tracel.api.rollback.RollbackError
import com.tracel.api.rollback.RollbackPlan
import com.tracel.engine.rollback.composer.planning.FULL_FLUSH_SECONDS
import com.tracel.platform.common.command.flag.ActionFilter
import com.tracel.platform.common.command.flag.Asked
import com.tracel.platform.common.command.flag.FlagProfile
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.flag.changes
import com.tracel.platform.common.command.flag.lists
import com.tracel.platform.common.command.flag.suggestFlags
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.preset.parse
import com.tracel.platform.common.command.rollback.RollbackAnswers
import com.tracel.platform.common.command.rollback.RollbackDesk
import com.tracel.platform.common.command.rollback.RollbackLimits
import com.tracel.platform.common.command.rollback.Undo
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.STAMP
import com.tracel.platform.common.util.text.asReason
import com.tracel.platform.common.util.text.badFlags
import com.tracel.platform.common.util.text.button
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.confirmHint
import com.tracel.platform.common.util.text.info
import com.tracel.platform.common.util.text.listed
import com.tracel.platform.common.util.text.needed
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.timeLine
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.usage
import com.tracel.platform.common.util.units.millisSince
import com.tracel.platform.common.util.units.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import java.time.Instant
import kotlin.time.Duration.Companion.milliseconds

private const val PLANNING_NOTICE_MILLIS = 3_000L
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

    public val branch: Branch = command("rollback", Permission.ROLLBACK) {
        run { it.caller.usage("rollback") }
        argument("flags", Takes.THE_REST, { caller, typed -> suggestFlags(FlagProfile.ROLLBACK, typed, server.lists(caller, presets)) }) {
            run { rollback(it.caller, presets.parse(it.words("flags"), it.caller, server.flags)) }
        }
        this += Undo(scope, desk, answers).branch
    }

    private fun rollback(caller: Caller, parsed: ParsedLookupArgs) {
        val asked = server.changes(caller, parsed)
        val reasons = when {
            parsed.errors.isNotEmpty() -> parsed.errors
            parsed.structureOnly && parsed.materialOnly -> listOf(tr("rollback.reason.opposites"))
            asked is Asked.Refused -> asked.reasons
            else -> emptyList()
        }
        if (asked !is Asked.Ready || reasons.isNotEmpty()) {
            return caller.badFlags("rollback.failed", reasons.asReason(), "rollback")
        }
        Telemetry.flags(Telemetry.ROLLBACK_FLAGS, parsed)
        if (!parsed.preview) Telemetry.rollbackReach(parsed)
        val now = Instant.now()
        scope.launch { rollback(caller, parsed, asked, now) }
    }

    private suspend fun rollback(caller: Caller, parsed: ParsedLookupArgs, asked: Asked.Ready, now: Instant) {
        val query = asked.query
        val halves = halvesOf(parsed, asked.actions)
        val upToNow = query.until?.isAfter(now.minusMillis(NOW_SLACK_MILLIS)) == true
        var started: Long
        var approved: Long? = null
        var notice: Job? = null
        val done = try {
            desk.rollback(caller, query) {
                started = System.nanoTime()
                notice = scope.launch {
                    delay(PLANNING_NOTICE_MILLIS.milliseconds)
                    caller.send("rollback.planning")
                }
                until = if (upToNow) Instant.now() else query.until
                how {
                    conflicts = if (parsed.strict) ConflictPolicy.SKIP else ConflictPolicy.OVERWRITE
                    mint = true
                    manyEntities = parsed.confirmed
                    beyondHistory = true
                }
                preview { plan ->
                    notice.cancel()
                    // Planned anew, it was agreed to already
                    if (approved != null) return@preview true
                    planned(caller, parsed, plan, millisSince(started))
                    approved = System.nanoTime()
                    !parsed.preview && (plan.isEmpty || !asksToConfirm(caller, parsed.confirmed, plan))
                }
            }
        } finally {
            notice?.cancel()
        }
        when (done) {
            is Res.Ok -> {
                val took = approved?.let(::millisSince) ?: 0
                Telemetry.rollbackDone(done.value, took)
                report(caller, done.value, took)
            }

            is Res.Err -> when (val error = done.error) {
                is RollbackError.Declined -> if (parsed.preview) show(caller, error.plan, halves)
                RollbackError.NothingToDo -> {
                    Telemetry.rollback("nothing to do")
                    caller.send("rollback.nothing", "halves" to halves)
                }

                else -> answers.refuse(caller, error, "rollback", planning = approved == null)
            }
        }
    }

    private fun planned(caller: Caller, parsed: ParsedLookupArgs, plan: RollbackPlan, tookMillis: Long) {
        if (tookMillis >= PLANNING_NOTICE_MILLIS && !parsed.preview) {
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
            tr("rollback.preview.would", "summary" to summary(plan.restores, plan.removals, plan.balance, plan.foreign).listed()),
        )
        scope.launch { plan.warm() }
    }

    private fun report(caller: Caller, done: RollbackApplied, tookMillis: Long) {
        val parts = summary(done.restored, done.removed, done.balance, done.foreign)
        if (parts.isEmpty()) return caller.card("rollback.done.title", tr("rollback.done.nothing"))
        caller.card(
            "rollback.done.title",
            tr("rollback.done.result", "parts" to parts.listed()),
            timeLine(tookMillis),
            Component.empty(),
            button("rollback.button.undo", ClickEvent.runCommand("/tracel rollback undo ${done.job.raw} #confirm")),
        )
    }

    private fun asksToConfirm(caller: Caller, confirmed: Boolean, plan: RollbackPlan): Boolean {
        if (confirmed) return false
        val beyond = plan.beyondHistory
        if (beyond == null || beyond.blocks == 0) return answers.asksToConfirm(caller, plan.blocks) { plan.entityTypes }
        caller.needed(tr("rollback.beyond.confirm", "date" to STAMP.format(beyond.began)), confirmHint())
        return true
    }
}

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

private fun summary(restored: Int, removed: Int, items: ItemBalance, foreign: Int): List<Component> = listOf(
    "restored" to restored,
    "removed" to removed,
    "returned" to items.taken + items.minted,
    "uncrafted" to items.unmade,
    "foreign" to foreign,
).filter { it.second > 0 }.map { [key, count] -> tr("rollback.summary.$key", "count" to count) }
