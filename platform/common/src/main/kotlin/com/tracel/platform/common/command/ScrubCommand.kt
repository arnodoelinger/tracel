package com.tracel.platform.common.command

import com.tracel.api.history.HistoryQuery
import com.tracel.api.result.Result
import com.tracel.api.result.TracelException
import com.tracel.api.scrub.ScrubError
import com.tracel.engine.common.io.attempt
import com.tracel.platform.common.command.flag.Asked
import com.tracel.platform.common.command.flag.FlagProfile
import com.tracel.platform.common.command.flag.ParsedLookupArgs
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.command.flag.changes
import com.tracel.platform.common.command.flag.lists
import com.tracel.platform.common.command.flag.suggestFlags
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.preset.parse
import com.tracel.platform.common.command.scrub.ScrubDesk
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.asReason
import com.tracel.platform.common.util.text.badFlags
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.unexpected
import com.tracel.platform.common.util.text.usage
import net.kyori.adventure.text.Component
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private const val PROGRESS_NANOS = 1_000_000_000L

/**
 * `/tracel scrub`: the mouse wheel as a time machine for the blocks around you.
 */
public class ScrubCommand(
    private val scope: CoroutineScope,
    private val desk: ScrubDesk,
    private val presets: PresetStore,
    private val server: GameServer,
) {
    public val branch: Branch = command("scrub", Permission.LOOKUP) {
        run { it.caller.usage("scrub") }
        word("stop", "scrub_stop") { run { stop(it.caller) } }
        argument("flags", Takes.THE_REST, { caller, typed -> suggestFlags(FlagProfile.ROLLBACK, typed, server.lists(caller, presets)) }) {
            run { start(it.caller, presets.parse(it.words("flags"), it.caller, server.flags)) }
        }
    }

    private fun start(caller: Caller, parsed: ParsedLookupArgs) {
        if (caller.uuid == null) return caller.send("scrub.players_only")
        when (val asked = server.changes(caller, parsed, ScopeLimits.MAX_BLOCK_RADIUS)) {
            is Asked.Refused -> caller.badFlags("scrub.failed", asked.reasons.asReason(), "scrub")
            is Asked.Ready -> {
                val job = scope.launch(start = CoroutineStart.LAZY) { scrub(caller, asked.query) }
                desk.reading(caller, job)
                job.start()
            }
        }
    }

    private fun stop(caller: Caller) {
        if (caller.uuid == null) return caller.send("scrub.players_only")
        if (!desk.stop(caller)) return caller.failed("scrub.failed", tr("scrub.reason.none"), tr("scrub.hint.none"))
        caller.send("scrub.stopped")
    }

    private suspend fun scrub(caller: Caller, query: HistoryQuery) {
        attempt {
            when (val done = desk.scrub(caller, query, progressTo(caller))) {
                is Result.Ok -> caller.card(
                    tr("scrub.started"),
                    tr("scrub.controls.scroll"),
                    tr("scrub.controls.shift"),
                    tr("scrub.controls.play"),
                    tr("scrub.controls.leave"),
                )

                is Result.Error -> refuse(caller, done.error)
            }
        }.onFailure {
            broken(caller, it)
        }
    }

    private fun progressTo(caller: Caller): (Long) -> Unit {
        var told = System.nanoTime()
        return { changes ->
            val now = System.nanoTime()
            if (now - told >= PROGRESS_NANOS) {
                told = now
                caller.sendActionBar(tr("scrub.reading", "records" to changes))
            }
        }
    }

    private fun refuse(caller: Caller, why: ScrubError) = when (why) {
        ScrubError.NoArea -> caller.badFlags("scrub.failed", tr("common.reason.need_scope"), "scrub")
        ScrubError.OtherWorld -> caller.badFlags("scrub.failed", tr("scrub.reason.other_world"), "scrub")
        ScrubError.NothingToShow -> caller.failed("scrub.failed", tr("scrub.reason.nothing"), tr("scrub.hint.nothing"))
        ScrubError.Offline, ScrubError.Revoked -> Unit
        is ScrubError.Unreadable -> broken(caller, TracelException(why.error))
    }

    private fun broken(caller: Caller, failure: Throwable) =
        caller.failed("scrub.failed", Component.text(unexpected(failure)), tr("scrub.hint.again"))
}
