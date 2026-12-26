package com.tracel.platform.paper.listener.session

import com.tracel.annotations.Observes
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.paper.server.handle
import net.minecraft.world.level.GameType
import org.bukkit.entity.Player
import org.bukkit.event.Listener
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryOpenEvent
import org.bukkit.event.player.PlayerGameModeChangeEvent
import org.bukkit.event.player.PlayerJoinEvent

/**
 * Tells what game mode each player is in, and when they open and let go of a container.
 */
internal class ActorFactsListener(private val actors: ActorCapture) : Listener {
    @Observes(ignoreCancelled = false)
    fun onJoin(event: PlayerJoinEvent) = actors.mode(event.player.handle)

    @Observes
    fun onChange(event: PlayerGameModeChangeEvent) =
        actors.mode(event.player.handle, GameType.valueOf(event.newGameMode.name))

    @Observes
    fun onOpen(event: InventoryOpenEvent) = actors.opened((event.player as Player).handle)

    @Observes(ignoreCancelled = false)
    fun onClose(event: InventoryCloseEvent) = actors.closed((event.player as Player).handle)
}
