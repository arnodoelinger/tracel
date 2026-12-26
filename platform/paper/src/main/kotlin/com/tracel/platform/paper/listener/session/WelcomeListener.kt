package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.platform.common.maintenance.Welcome
import com.tracel.platform.paper.command.PaperCaller
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent

/**
 * Tells [welcome] who joined.
 */
internal class WelcomeListener(private val welcome: Welcome) : Listener {
    @Observes
    fun onJoin(event: PlayerJoinEvent) = welcome.joined(PaperCaller(event.player))
}
