package com.tracel.platform.common.command

import com.tracel.platform.common.command.flag.Actions
import com.tracel.platform.common.command.inventory.InventoryDesk
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.GameServer
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.common.command.tree.Suggestion
import com.tracel.platform.common.command.tree.Takes
import com.tracel.platform.common.command.tree.command
import com.tracel.platform.common.command.tree.starting
import com.tracel.platform.common.lookup.line.NamePresenter
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.server.game
import com.tracel.platform.common.util.text.STAMP
import com.tracel.platform.common.util.text.card
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.joined
import com.tracel.platform.common.util.text.plain
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.text.unexpected
import com.tracel.platform.common.util.text.usage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component
import java.time.Instant
import java.util.*

/**
 * `/tracel see`: what a player has on them or in their ender chest.
 */
public class SeeCommand(
    private val scope: CoroutineScope,
    private val desk: InventoryDesk,
    private val server: GameServer,
) {
    public val branch: Branch = command("see", Permission.INVENTORY) {
        run { it.caller.usage("see") }
        for (what in listOf(Actions.INVENTORY, Actions.ENDER_CHEST)) word(what, "see_$what") {
            run { it.caller.usage("see") }
            argument("player", Takes.WORD, { _, typed -> server.players.map(::Suggestion).starting(typed) }) {
                run { see(it.caller, what, it.text("player")) }
            }
        }
    }

    public val peek: Branch = command("peek", Permission.INVENTORY) {
        for (what in listOf(Actions.INVENTORY, Actions.ENDER_CHEST)) word(what, "see_$what") {
            argument("player", Takes.WORD) {
                argument("millis", Takes.WORD) {
                    run { call ->
                        val player = runCatching { UUID.fromString(call.text("player")) }.getOrNull() ?: return@run
                        val millis = call.text("millis").toLongOrNull() ?: return@run
                        open(call.caller, what, player, game.playerName(player) ?: player.toString(), millis)
                    }
                }
            }
        }
    }

    private fun see(caller: Caller, what: String, name: String) {
        val player = server.player(name)
        if (player != null) return open(caller, what, player, name, null)
        caller.failed("see.failed", tr("common.reason.unknown_player", "name" to name), tr("see.hint.name"))
    }

    private fun open(
        caller: Caller,
        what: String,
        player: UUID,
        name: String,
        millis: Long?,
    ) {
        val _ = scope.launch {
            runCatching { show(caller, what, player, name, millis) }.onFailure {
                caller.failed("see.failed", Component.text(unexpected(it)), tr("see.hint.again"))
            }
        }
    }

    private suspend fun show(
        caller: Caller,
        what: String,
        player: UUID,
        name: String,
        millis: Long?,
    ) {
        val title = if (millis == null) tr("see.title.$what", "name" to name)
        else tr("see.title.then", "name" to name, "time" to STAMP.format(Instant.ofEpochMilli(millis)))
        val left = desk.show(
            caller = caller,
            title = title.plain(caller.locale),
            player = player,
            stash = what == Actions.ENDER_CHEST,
            millis = millis,
        ) ?: return
        if (left.isEmpty()) caller.send("lookup.no_matches") else caller.card(title, left.map(::line).joined())
    }

    private fun line(stack: Stack): Component =
        Component.textOfChildren(Component.text("${stack.count}x "), NamePresenter.of(stack.name))
}
