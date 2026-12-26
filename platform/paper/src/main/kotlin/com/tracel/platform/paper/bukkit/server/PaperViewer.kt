package com.tracel.platform.paper.bukkit.server

import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.chunkKey
import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.engine.model.world.unpackCellX
import com.tracel.engine.model.world.unpackCellY
import com.tracel.engine.model.world.unpackCellZ
import com.tracel.platform.common.scrub.Outline
import com.tracel.platform.common.server.Viewer
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import io.papermc.paper.math.Position
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import org.bukkit.Chunk
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.block.data.BlockData
import org.bukkit.entity.BlockDisplay
import org.bukkit.entity.Display
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import org.bukkit.util.Transformation
import org.joml.Quaternionf
import org.joml.Vector3f

private const val THICKNESS = 0.05f
private const val SHOWN_AT_ONCE = 8_192

/**
 * A player of this server, and what only they see.
 */
@Suppress("UnstableApiUsage")
internal class PaperViewer(private val plugin: Plugin, private val player: Player) : Viewer {
    override val world: WorldId get() = WorldId(player.world.uid)
    override val isOnline: Boolean get() = player.isOnline
    override val ping: Int get() = player.ping
    override val heldSlot: Int get() = player.inventory.heldItemSlot
    override val chunkX: Int get() = player.location.blockX shr 4
    override val chunkZ: Int get() = player.location.blockZ shr 4

    override fun show(blocks: Map<Long, String>) {
        val shown = HashMap<Position, BlockData>(blocks.size * 2)
        for ([cell, data] in blocks) shown[at(cell)] = BlockDataCache.of(data) ?: continue
        player.sendMultiBlockChange(shown)
    }

    // Read on the regions that own them. A chunk that is not loaded comes fresh when it is
    override fun showReal(world: WorldId, cells: Collection<Long>) {
        val real = Bukkit.getWorld(world.uuid) ?: return
        for ([chunk, there] in cells.groupBy { chunkKey(unpackCellX(it), unpackCellZ(it)) }) {
            val x = chunkKeyX(chunk)
            val z = chunkKeyZ(chunk)
            for (some in there.chunked(SHOWN_AT_ONCE)) Bukkit.getRegionScheduler().run(plugin, real, x, z) {
                if (!player.isOnline || !real.isChunkLoaded(x, z)) return@run
                player.sendMultiBlockChange(
                    some.associate { at(it) to real.getBlockData(unpackCellX(it), unpackCellY(it), unpackCellZ(it)) },
                )
            }
        }
    }

    override fun draw(lines: List<Outline.Line>): Viewer.Drawing? {
        if (!ClientEntities.works) return null
        val drawn = lines.filter { player.isChunkSent(Chunk.getChunkKey(it.x shr 4, it.z shr 4)) }
            .associateBy { player.world.createEntity(Location(player.world, it.x.toDouble(), it.y.toDouble(), it.z.toDouble()), BlockDisplay::class.java) }
        if (drawn.isEmpty()) return null
        ClientEntities.send(
            player,
            drawn.flatMap { [display, line] ->
                display.look(line)
                ClientEntities.appear(display, line.x, line.y, line.z)
            },
        )
        return Beams(drawn)
    }

    override fun bar(text: Component) = player.sendActionBar(text)

    override fun after(ticks: Long, gone: () -> Unit, work: () -> Unit) {
        val task = if (ticks <= 0) player.scheduler.run(plugin, { work() }, gone)
        else player.scheduler.runDelayed(plugin, { work() }, gone, ticks)
        if (task == null) gone()
    }

    // The server makes no entity of them, only the packets
    private inner class Beams(private val drawn: Map<BlockDisplay, Outline.Line>) : Viewer.Drawing {
        override fun fade(ticks: Int) = ClientEntities.send(
            player,
            drawn.mapNotNull { [display, line] ->
                display.interpolationDelay = 0
                display.interpolationDuration = ticks
                display.transformation = beam(line, 0f)
                ClientEntities.update(display)
            },
        )

        override fun remove() {
            if (!player.isOnline) return
            ClientEntities.gone(drawn.keys.map { it.entityId }.toIntArray())?.let { ClientEntities.send(player, listOf(it)) }
        }
    }

    private fun BlockDisplay.look(line: Outline.Line) {
        block = Material.WHITE_CONCRETE.createBlockData()
        brightness = Display.Brightness(15, 15)
        displayWidth = line.length + 2f
        displayHeight = line.length + 2f
        transformation = beam(line, THICKNESS)
    }

    private fun beam(line: Outline.Line, thick: Float): Transformation {
        val size = Vector3f(line.dx + thick, line.dy + thick, line.dz + thick)
        return Transformation(Vector3f(-thick / 2), Quaternionf(), size, Quaternionf())
    }

    private fun at(cell: Long): Position = Position.block(unpackCellX(cell), unpackCellY(cell), unpackCellZ(cell))
}
