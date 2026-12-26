package com.tracel.platform.paper.listener.world.chronicle

import com.tracel.annotations.Observes
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.shadow.UnseenChanges
import com.tracel.platform.paper.listener.TracelListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.ChunkUnloadEvent
import org.bukkit.event.world.WorldUnloadEvent
import org.bukkit.plugin.Plugin

/**
 * Feeds [UnseenChanges]: a chunk is shadowed as it loads and looked at once more as it unloads, and every player
 * has the chunks around them looked at each second, on their own region thread.
 */
internal class UnseenListener(
    capture: EventCapture,
    private val plugin: Plugin,
    private val scope: CoroutineScope,
    private val unseen: UnseenChanges,
) : TracelListener(capture) {
    init {
        unseen.start()
        for (player in Bukkit.getOnlinePlayers()) follow(player)
    }

    @Observes
    fun onLoad(event: ChunkLoadEvent) = unseen.watch(event.chunk)

    @Observes
    fun onUnload(event: ChunkUnloadEvent) = unseen.unload(event.chunk)

    @Observes
    fun onWorldUnload(event: WorldUnloadEvent) = unseen.unload(event.world)

    @Observes
    fun onJoin(event: PlayerJoinEvent) = follow(event.player)

    // The task dies with the player's entity, or with everything else when a developer stops Tracel
    private fun follow(player: Player) {
        player.scheduler.runAtFixedRate(plugin, { task ->
            if (scope.isActive) unseen.around(player) else task.cancel()
        }, null, EVERY_TICKS, EVERY_TICKS)
    }

    companion {
        private const val EVERY_TICKS = 20L
    }
}
