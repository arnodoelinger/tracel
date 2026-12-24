package com.tracel.platform.paper.command.action

import com.tracel.api.item.ItemHolder
import com.tracel.api.result.Res
import com.tracel.api.rollback.ConflictPolicy
import com.tracel.api.rollback.RollbackError
import com.tracel.api.rollback.RollbackPlan
import com.tracel.engine.rollback.composer.planning.FULL_FLUSH_SECONDS
import com.tracel.platform.paper.api.CommandApi
import com.tracel.platform.paper.command.action.support.RollbackLimits
import com.tracel.platform.paper.command.action.support.actor
import com.tracel.platform.paper.command.args.action.ActionFilter
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.args.rollback.FilterResult
import com.tracel.platform.paper.command.args.rollback.RollbackArgument
import com.tracel.platform.paper.command.highlight.Highlights
import com.tracel.platform.paper.command.presenter.RollbackPresenter
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.util.text.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.time.Instant
import java.util.*
import kotlin.time.Duration.Companion.milliseconds

private const val PLANNING_NOTICE_MILLIS = 3_000L
private const val NOW_SLACK_MILLIS = 1_000L

/**
 * Action responsible for orchestrating rollback operations, retries, and previews.
 */
class RollbackAction internal constructor(
    private val scope: CoroutineScope,
    private val limits: RollbackLimits,
    private val api: CommandApi,
    private val highlights: Highlights? = null,
) {
    companion {
        const val GHOST_SECONDS = 10
    }

    /**
     * Orchestrates rollback operations, retries, and previews, and then
     * rolls back what needed.
     */
    fun execute(sender: CommandSender, parsed: ParsedLookupArgs) {
        val asked = Instant.now()
        if (parsed.errors.isNotEmpty()) {
            RollbackPresenter.refused(
                sender,
                parsed.errors.asReason(),
                tr("common.hint.fix_flags", "command" to "rollback")
            )
            return
        }

        if (parsed.structureOnly && parsed.materialOnly) {
            RollbackPresenter.refused(
                sender,
                tr("rollback.reason.opposites"),
                tr("common.hint.fix_flags", "command" to "rollback")
            )
            return
        }

        when (val filter = RollbackArgument.build(sender, parsed)) {
            is FilterResult.Rejected -> {
                RollbackPresenter.refused(
                    sender,
                    filter.reasons.asReason(),
                    tr("common.hint.fix_flags", "command" to "rollback")
                )
            }

            is FilterResult.Ok -> scope.launch {
                Telemetry.flags(Telemetry.ROLLBACK_FLAGS, parsed)
                if (!parsed.preview) Telemetry.rollbackReach(parsed)
                val upToNow = filter.query.until?.isAfter(asked.minusMillis(NOW_SLACK_MILLIS)) == true
                rollBack(sender, parsed, filter, upToNow)
            }
        }
    }

    @Suppress("DestructuringDeclaration")
    private suspend fun rollBack(
        sender: CommandSender,
        parsed: ParsedLookupArgs,
        filter: FilterResult.Ok,
        upToNow: Boolean,
    ) {
        val query = filter.query
        val halves = halvesOf(parsed, filter.actions)
        var approved: Long? = null
        val done = api.rollbacks(sender.actor()).borrow(query.area) {
            val started = System.nanoTime()
            val notice = scope.launch {
                delay(PLANNING_NOTICE_MILLIS.milliseconds)
                sender.say(tr("rollback.planning"))
            }
            try {
                rollback(checkNotNull(query.since), query.what) {
                    until = if (upToNow) Instant.now() else query.until
                    how {
                        conflicts = if (parsed.strict) ConflictPolicy.SKIP else ConflictPolicy.OVERWRITE
                        mint = true
                        manyEntities = parsed.confirmed
                    }
                    preview { plan ->
                        notice.cancel()
                        // Planned anew, it was agreed to already
                        if (approved != null) return@preview true
                        tellPlanned(sender, parsed, plan, (System.nanoTime() - started) / 1_000_000)
                        approved = System.nanoTime()
                        !parsed.preview &&
                                (plan.isEmpty || !limits.askedToConfirm(sender, parsed.confirmed, plan.blocks) { plan.entityTypes })
                    }
                }
            } finally {
                notice.cancel()
            }
        }
        when (done) {
            is Res.Ok -> {
                val took = (System.nanoTime() - (approved ?: System.nanoTime())) / 1_000_000
                Telemetry.rollbackDone(done.value, took)
                RollbackPresenter.report(sender, done.value, took)
            }

            is Res.Err -> when (val error = done.error) {
                is RollbackError.Declined -> if (parsed.preview) show(sender, error.plan, halves)

                RollbackError.NothingToDo -> {
                    Telemetry.rollback("nothing to do")
                    sender.send("rollback.nothing", "halves" to halves)
                }

                else -> refuse(sender, error, planning = approved == null)
            }
        }
    }

    private fun tellPlanned(sender: CommandSender, parsed: ParsedLookupArgs, plan: RollbackPlan, tookMillis: Long) {
        if (tookMillis >= PLANNING_NOTICE_MILLIS && !parsed.preview) {
            sender.say(
                tr(
                    "rollback.planned",
                    "count" to plan.blocks,
                    "seconds" to "%.1f".format(Locale.ROOT, tookMillis / 1000.0),
                ),
            )
        }
        if (plan.imported > 0) sender.say(info(tr("rollback.imported", "count" to plan.imported)))
        if (!plan.complete) sender.say(info(tr("rollback.not_flushed", "seconds" to FULL_FLUSH_SECONDS)))
    }

    private fun show(sender: CommandSender, plan: RollbackPlan, halves: Component) {
        val ghosts = if (sender is Player && highlights != null) {
            highlights.ghost(sender, plan.blockChanges, GHOST_SECONDS)
        } else 0
        RollbackPresenter.preview(sender, plan, halves, ghosts, GHOST_SECONDS)
        scope.launch { plan.warm() }
    }

    private fun halvesOf(parsed: ParsedLookupArgs, actions: ActionFilter): Component {
        val structure = !parsed.materialOnly && actions.structural
        val material = !parsed.structureOnly && actions.material && parsed.entities.isEmpty() && parsed.text == null
        return tr(
            when {
                structure && material -> "rollback.halves.both"
                structure -> "rollback.halves.blocks"
                material -> "rollback.halves.items"
                else -> "rollback.halves.neither"
            }
        )
    }

    private fun refuse(sender: CommandSender, error: RollbackError, planning: Boolean) {
        when (error) {
            RollbackError.Busy -> sender.send("common.busy")

            is RollbackError.Unreachable -> unreachable(sender, error.holder, error.reason)
            is RollbackError.AddonMissing -> unreachable(sender, error.holder, error.reason)
            is RollbackError.WorldNotLoaded -> worldNotLoaded(sender, error.world)

            is RollbackError.Stale -> {
                Telemetry.rollback("stale")
                RollbackPresenter.refused(
                    sender,
                    tr("rollback.reason.stale", "attempts" to error.attempts),
                    tr("rollback.hint.stale"),
                )
            }

            is RollbackError.Blocked -> {
                Telemetry.rollback("blocked")
                RollbackPresenter.refused(sender, tr("rollback.reason.blocked"), tr("rollback.hint.blocked"))
            }

            is RollbackError.Failed -> failed(sender, error.message, planning)
            is RollbackError.Unsupported -> failed(sender, error.reason, planning)
            else -> failed(sender, error.toString(), planning)
        }
    }

    private fun unreachable(sender: CommandSender, holder: ItemHolder, reason: String) {
        Telemetry.rollback("unreachable")
        RollbackPresenter.refused(
            sender,
            RollbackPresenter.unreachable(holder, reason),
            tr("rollback.hint.unreachable"),
        )
    }

    private fun worldNotLoaded(sender: CommandSender, world: UUID) {
        Telemetry.rollback("unreachable")
        RollbackPresenter.refused(sender, RollbackPresenter.worldNotLoaded(world), tr("rollback.hint.unreachable"))
    }

    private fun failed(sender: CommandSender, message: String, planning: Boolean) {
        val reason = said(message)
        if (planning) {
            Telemetry.rollback("plan failed")
            RollbackPresenter.refused(
                sender,
                tr("rollback.reason.plan_failed", "reason" to reason),
                tr("rollback.hint.again")
            )
        } else {
            Telemetry.rollback("failed")
            RollbackPresenter.refused(sender, Component.text(reason), tr("rollback.hint.again"))
        }
    }
}
