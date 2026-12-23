package com.tracel.platform.paper.command.action

import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.platform.paper.bukkit.command.requirePlayer
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.listener.session.specifics.InspectorState
import com.tracel.platform.paper.util.text.send
import com.tracel.platform.paper.util.text.tr
import org.bukkit.command.CommandSender

/**
 * Action responsible for toggling the inspector mode for players.
 */
class InspectAction internal constructor(private val inspectors: InspectorState, private val genesis: GenesisAudit?) {
    /**
     * Toggles the inspector mode. Only for players.
     */
    fun execute(sender: CommandSender) {
        val player = sender.requirePlayer(tr("inspect.players_only")) ?: return
        val active = inspectors.toggle(player.uniqueId)
        if (active) BlockPlace.of(player.location)?.let { genesis?.request(LookupArea.Chunks(it, PREFETCH)) }
        player.send(if (active) "inspect.on" else "inspect.off")
    }

    companion {
        private const val PREFETCH = 2
    }
}
