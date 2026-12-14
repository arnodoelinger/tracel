package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.model.cause.CauseKind
import com.tracel.platform.paper.bukkit.command.GapCommand
import com.tracel.platform.paper.bukkit.command.VANILLA_NAMESPACE
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.services.TracelServices
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerCommandPreprocessEvent
import org.bukkit.event.server.RemoteServerCommandEvent
import org.bukkit.event.server.ServerCommandEvent

/**
 * `/give`, `/clear`, `/item` listener.
 */
class GapCommandListener(services: TracelServices) : TracelListener(services) {
    @Observes
    fun onPlayerCommand(event: PlayerCommandPreprocessEvent) {
        if (event.isCancelled) return
        touched(event.message.removePrefix("/"), event.player)
    }

    @Observes
    fun onServerCommand(event: ServerCommandEvent) {
        if (!event.isCancelled) touched(event.command.removePrefix("/"), null)
    }

    @Observes
    fun onRemoteCommand(event: RemoteServerCommandEvent) {
        if (!event.isCancelled) touched(event.command.removePrefix("/"), null)
    }

    private fun touched(line: String, sender: Player?) {
        val tokens = line.trim().split(Regex("\\s+"))
        val name = tokens.firstOrNull()?.lowercase()?.removePrefix(VANILLA_NAMESPACE) ?: return
        if (name !in GapCommand.literals) return
        if (sender != null && !sender.hasPermission("minecraft.command.$name")) return
        val target = tokens.getOrNull(1)
        val players = target?.takeIf { !it.startsWith("@") }?.let { Bukkit.getPlayerExact(it) }?.let(::listOf)
            ?: Bukkit.getOnlinePlayers().toList()
        for (player in players) settle(player)
    }

    private fun settle(player: Player) {
        for (delay in SETTLE_TICKS) {
            later(player, delay) {
                material.reconcile(
                    listOf(player.inventory),
                    player,
                    CauseKind.NATURAL,
                    anonymous = true
                )
            }
        }
    }

    companion {
        private val SETTLE_TICKS = longArrayOf(1L, 5L, 20L)
    }
}
