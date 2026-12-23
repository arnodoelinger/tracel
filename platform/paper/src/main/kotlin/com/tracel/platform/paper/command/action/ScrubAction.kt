package com.tracel.platform.paper.command.action

import com.tracel.api.result.Res
import com.tracel.api.result.TracelException
import com.tracel.api.scrub.ScrubError
import com.tracel.platform.paper.api.CommandApi
import com.tracel.platform.paper.command.args.lookup.ParsedLookupArgs
import com.tracel.platform.paper.command.args.rollback.FilterResult
import com.tracel.platform.paper.command.args.rollback.RollbackArgument
import com.tracel.platform.paper.command.scrub.Scrubs
import com.tracel.platform.paper.util.text.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/**
 * `/tracel scrub`: the mouse wheel as a time machine for the blocks around you.
 */
internal class ScrubAction(private val scope: CoroutineScope, private val scrubs: Scrubs, private val api: CommandApi) {
    /**
     * Reads the blocks the flags name and puts [sender] into the scrub of them.
     */
    fun execute(sender: CommandSender, parsed: ParsedLookupArgs) {
        if (sender !is Player) return sender.send("scrub.players_only")
        if (parsed.errors.isNotEmpty()) return refuse(sender, parsed.errors.asReason())

        when (val filter = RollbackArgument.build(sender, parsed, wholeWorld = true)) {
            is FilterResult.Rejected -> refuse(sender, filter.reasons.asReason())
            is FilterResult.Ok -> {
                val job = scope.launch(start = CoroutineStart.LAZY) { scrub(sender, filter) }
                scrubs.reading(sender, job)
                job.invokeOnCompletion { scrubs.read(sender, job) }
                job.start()
            }
        }
    }

    /**
     * Ends the scrub of [sender], or the read of it that is still going.
     */
    fun stop(sender: CommandSender) {
        if (sender !is Player) return sender.send("scrub.players_only")
        if (scrubs.cancelRead(sender)) return sender.send("scrub.stopped")
        if (scrubs.of(sender) == null) {
            return sender.failed("scrub.failed", tr("scrub.reason.none"), tr("scrub.hint.none"))
        }
        scrubs.end(sender)
        sender.send("scrub.stopped")
    }

    private suspend fun scrub(player: Player, filter: FilterResult.Ok) {
        try {
            when (val done = api.scrubbing.scrub(player, filter.query, readingOf(player))) {
                is Res.Ok -> player.report(
                    tr("scrub.started"),
                    Component.empty(),
                    tr("scrub.controls.scroll"),
                    tr("scrub.controls.shift"),
                    tr("scrub.controls.play"),
                    tr("scrub.controls.leave"),
                )
                is Res.Err -> refuse(player, done.error)
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            broken(player, failure)
        }
    }

    private fun readingOf(player: Player): (Long) -> Unit {
        var told = System.nanoTime()
        return { changes ->
            val now = System.nanoTime()
            if (now - told >= PROGRESS_NANOS) {
                told = now
                player.sendActionBar(tr("scrub.reading", "records" to changes))
            }
        }
    }

    private fun refuse(player: Player, why: ScrubError) = when (why) {
        ScrubError.NoArea -> refuse(player, tr("common.reason.need_scope"))
        ScrubError.OtherWorld -> refuse(player, tr("scrub.reason.other_world"))
        ScrubError.NothingToShow -> player.failed("scrub.failed", tr("scrub.reason.nothing"), tr("scrub.hint.nothing"))
        ScrubError.Offline, ScrubError.Revoked -> Unit
        is ScrubError.Unreadable -> broken(player, TracelException(why.error))
    }

    private fun broken(player: Player, failure: Exception) =
        player.failed("scrub.failed", Component.text(unexpected(failure)), tr("scrub.hint.again"))

    private fun Audience.report(vararg lines: Component) = say(newlines(*lines))

    private fun refuse(sender: CommandSender, reason: Component) =
        sender.failed("scrub.failed", reason, tr("common.hint.fix_flags", "command" to "scrub"))

    companion {
        private const val PROGRESS_NANOS = 1_000_000_000L
    }
}
