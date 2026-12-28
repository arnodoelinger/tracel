package com.tracel.platform.paper.server

import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.chunkKey
import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.engine.model.world.unpackCellX
import com.tracel.engine.model.world.unpackCellZ
import com.tracel.platform.game.server.GameViewer
import net.kyori.adventure.text.Component
import net.minecraft.server.level.ServerPlayer
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin

/**
 * [GameViewer] of `Paper`, whose chunks have threads of their own.
 */
internal class PaperViewer(private val plugin: Plugin, private val bukkit: Player) : GameViewer() {
    override val player: ServerPlayer get() = bukkit.handle
    override val isOnline: Boolean get() = bukkit.isOnline

    override fun sees(cx: Int, cz: Int): Boolean = bukkit.isChunkSent(Chunk.getChunkKey(cx, cz))

    override fun reaches(other: ServerPlayer): Boolean = super.reaches(other) && Bukkit.isOwnedByCurrentRegion(other.bukkit)

    override fun showReal(world: WorldId, cells: Collection<Long>) {
        val real = Bukkit.getWorld(world.uuid) ?: return
        for ([chunk, there] in cells.groupBy { chunkKey(unpackCellX(it), unpackCellZ(it)) }) {
            Bukkit.getRegionScheduler().run(plugin, real, chunkKeyX(chunk), chunkKeyZ(chunk)) {
                if (bukkit.isOnline && bukkit.world == real) showReal(real.handle, there)
            }
        }
    }

    override fun bar(text: Component) = bukkit.sendActionBar(text)

    override fun after(ticks: Long, gone: () -> Unit, work: () -> Unit) {
        val task = if (ticks <= 0) bukkit.scheduler.run(plugin, { work() }, gone)
        else bukkit.scheduler.runDelayed(plugin, { work() }, gone, ticks)
        if (task == null) gone()
    }
}
