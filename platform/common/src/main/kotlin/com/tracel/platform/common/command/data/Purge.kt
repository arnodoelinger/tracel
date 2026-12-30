package com.tracel.platform.common.command.data

import com.tracel.api.admin.Admin
import com.tracel.api.admin.PurgeCategory
import com.tracel.api.admin.PurgeRequest
import com.tracel.api.result.Result
import com.tracel.platform.common.command.flag.lists
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.util.text.asReason
import com.tracel.platform.common.util.text.badFlags
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.confirmFooter
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.recordsLine
import com.tracel.platform.common.util.text.rowsLine
import com.tracel.platform.common.util.text.say
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.sizeLine
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.usage
import com.tracel.platform.common.util.units.formatCount
import com.tracel.platform.common.util.units.formatMib
import com.tracel.platform.common.util.units.shortSpan
import net.kyori.adventure.text.Component
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * `/tracel data purge`: history thrown away, all of it or what the filters pick.
 */
internal class Purge(
    private val scope: CoroutineScope,
    private val admin: Admin,
    private val server: GameServer,
) {
    val branch: Branch = command("purge") {
        run { it.caller.usage("data purge") }
        argument("filters", Takes.THE_REST, { caller, typed -> suggestPurge(typed, server.lists(caller), server.everyPlayer()) }) {
            run { purge(it.caller, it.words("filters")) }
        }
    }

    private fun purge(caller: Caller, tokens: List<String>) {
        val args = parsePurge(tokens)
        val command = "/tracel data purge " + tokens.filterNot { it.equals("#confirm", ignoreCase = true) }.joinToString(" ")
        when {
            args.errors.isNotEmpty() -> refuse(caller, args.errors)
            args.isEmpty -> caller.usage("data purge")
            args.everything && args.confirmed -> purgeEverything(caller)
            args.everything -> caller.card(
                "purge.preview.title",
                tr("purge.preview.all"),
                sizeLine(caller.locale, admin.storeBytes),
                Component.empty(),
                confirmFooter(command),
            )

            else -> {
                val request = requestOf(caller, args) ?: return
                if (args.confirmed) purge(caller, request) else preview(caller, args, request, command)
            }
        }
    }

    private fun refuse(caller: Caller, reasons: List<Component>) =
        caller.badFlags("purge.failed", reasons.asReason(), "data purge")

    private fun requestOf(caller: Caller, args: PurgeArgs): PurgeRequest? {
        val problems = ArrayList<Component>()
        val world = args.world?.let { server.world(it) }
        if (args.world != null && world == null) problems += tr("common.reason.unknown_world", "name" to args.world)
        val player = args.player?.let { server.player(it) }
        if (args.player != null && player == null) problems += tr("common.reason.unknown_player", "name" to args.player)
        if (args.player != null && PurgeCategory.CONTAINERS in args.categories) {
            problems += tr("purge.reason.containers_player")
        }
        if (problems.isNotEmpty()) {
            refuse(caller, problems)
            return null
        }
        val every = PurgeCategory.entries.toSet()
        return PurgeRequest(
            categories = args.categories.ifEmpty { if (player == null) every else every - PurgeCategory.CONTAINERS },
            before = args.olderMillis?.let { Instant.now().minusMillis(it) },
            world = world,
            player = player,
        )
    }

    private fun preview(caller: Caller, args: PurgeArgs, request: PurgeRequest, command: String) {
        caller.send("purge.counting")
        scope.launch {
            val report = when (val got = admin.previewPurge(request)) {
                is Result.Ok -> got.value
                is Result.Error -> return@launch caller.failed("purge.failed", got.error)
            }
            if (report.matched == 0L) return@launch caller.say(tr("purge.preview.nothing"))
            val tallies = report.tallies.map { [category, tally] ->
                tr(
                    "purge.preview.line",
                    "category" to label(category),
                    "matched" to formatCount(caller.locale, tally.matched),
                    "total" to formatCount(caller.locale, tally.total),
                )
            }
            caller.card(
                "purge.preview.title",
                tr("purge.preview.categories", "list" to request.categories.map(::label).joined()),
                args.olderMillis?.let { tr("purge.preview.older", "span" to shortSpan(it)) },
                args.world?.let { tr("purge.preview.world", "name" to it) },
                args.player?.let { tr("purge.preview.player", "name" to it) },
                Component.empty(),
                *tallies.toTypedArray(),
                recordsLine(caller.locale, report.oldest, report.newest),
                rowsLine(caller.locale, report.rows),
                Component.empty(),
                confirmFooter(command),
            )
        }
    }

    private fun purge(caller: Caller, request: PurgeRequest) {
        scope.launch {
            val done = admin.purge(
                request = request,
                onStart = { caller.send("purge.start") },
                onWait = { caller.send("purge.waiting") },
            )
            val report = when (done) {
                is Result.Ok -> done.value
                is Result.Error -> return@launch caller.failed("purge.failed", done.error)
            }
            val tallies = report.tallies.map { [category, tally] ->
                tr(
                    "purge.report.line",
                    "category" to label(category),
                    "matched" to formatCount(caller.locale, tally.matched),
                )
            }
            val freed = tr("purge.report.freed", "size" to formatMib(caller.locale, report.bytes))
            caller.card(
                "purge.done",
                *tallies.toTypedArray(),
                recordsLine(caller.locale, report.oldest, report.newest),
                rowsLine(caller.locale, report.rows),
                freed.takeIf { report.bytes > 0 },
            )
        }
    }

    private fun purgeEverything(caller: Caller) {
        scope.launch {
            when (val done = admin.purgeEverything { caller.send("purge.waiting") }) {
                is Result.Error -> caller.failed("purge.failed", done.error)
                is Result.Ok -> caller.card(
                    "purge.done",
                    sizeLine(caller.locale, done.value.bytes),
                    recordsLine(caller.locale, done.value.oldest, done.value.newest),
                    rowsLine(caller.locale, done.value.rows),
                )
            }
        }
    }

    private fun label(category: PurgeCategory): Component = tr("purge.category.${category.name.lowercase()}")
}
