package com.tracel.platform.mod.server

import com.tracel.engine.model.world.WorldId
import com.tracel.platform.game.server.GameViewer
import com.tracel.platform.game.worldId
import com.tracel.platform.mod.command.PlayerScreen
import net.kyori.adventure.text.Component
import net.minecraft.server.level.ServerPlayer

/**
 * [GameViewer] of a server with one thread.
 */
internal class ModViewer(private var known: ServerPlayer) : GameViewer() {
    // The game makes another one after every death
    override val player: ServerPlayer get() = known.level().server.playerList.getPlayer(known.uuid)?.also { known = it } ?: known
    override val isOnline: Boolean get() = !player.hasDisconnected()

    override fun sees(cx: Int, cz: Int): Boolean = player.chunkTrackingView.contains(cx, cz)

    override fun showReal(world: WorldId, cells: Collection<Long>) {
        val level = player.level()
        if (level.worldId == world) showReal(level, cells)
    }

    override fun bar(text: Component) = PlayerScreen(player).sendActionBar(text)

    override fun after(ticks: Long, gone: () -> Unit, work: () -> Unit) {
        val run = { if (isOnline) work() else gone() }
        if (ticks <= 0) player.level().server.execute(run) else ModTicks.after(ticks, run)
    }
}
