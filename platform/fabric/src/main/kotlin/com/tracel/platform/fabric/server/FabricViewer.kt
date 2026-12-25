package com.tracel.platform.fabric.server

import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.unpackCellX
import com.tracel.engine.model.world.unpackCellY
import com.tracel.engine.model.world.unpackCellZ
import com.tracel.platform.common.scrub.Outline
import com.tracel.platform.common.server.Viewer
import com.tracel.platform.fabric.capture.items.level
import com.tracel.platform.fabric.command.PlayerScreen
import com.tracel.platform.fabric.live.BlockStates
import net.kyori.adventure.text.Component
import net.minecraft.core.BlockPos
import net.minecraft.network.protocol.BundlerInfo
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ClientboundBundlePacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.level.block.state.BlockState
private const val THICKNESS = 0.05f

/**
 * A player of this server, and what only they see.
 */
internal class FabricViewer(private var known: ServerPlayer) : Viewer {
    // The game makes another one after every death
    private val player: ServerPlayer
        get() = known.level().server.playerList.getPlayer(known.uuid)?.also { known = it } ?: known
    override val world: WorldId get() = player.level().worldId
    override val isOnline: Boolean get() = !player.hasDisconnected()
    override val ping: Int get() = player.connection.latency()
    override val heldSlot: Int get() = player.inventory.selectedSlot
    override val chunkX: Int get() = player.chunkPosition().x
    override val chunkZ: Int get() = player.chunkPosition().z

    override fun show(blocks: Map<Long, String>) = send(blocks.mapNotNull { [cell, data] -> BlockStates.of(data)?.let { cell to it } })

    // A chunk that is not loaded comes fresh when it is
    override fun showReal(world: WorldId, cells: Collection<Long>) {
        val level = player.level()
        if (level.worldId != world) return
        send(
            cells.mapNotNull {
                val chunk = level.chunkSource.getChunkNow(unpackCellX(it) shr 4, unpackCellZ(it) shr 4) ?: return@mapNotNull null
                it to chunk.getBlockState(at(it))
            },
        )
    }

    override fun draw(lines: List<Outline.Line>): Viewer.Drawing? {
        val sent = player.chunkTrackingView
        val drawn = lines.filter { sent.contains(it.x shr 4, it.z shr 4) }.map { DisplayBeam(player.level(), it, THICKNESS) }
        if (drawn.isEmpty()) return null
        bundle(drawn.flatMap { listOf(it.appears, it.looks) })
        return Beams(drawn)
    }

    override fun bar(text: Component) = PlayerScreen(player).sendActionBar(text)

    override fun after(ticks: Long, gone: () -> Unit, work: () -> Unit) {
        val run = { if (isOnline) work() else gone() }
        if (ticks <= 0) player.level().server.execute(run) else FabricTicks.after(ticks, run)
    }

    private inner class Beams(private val drawn: List<DisplayBeam>) : Viewer.Drawing {
        override fun fade(ticks: Int) {
            drawn.forEach { it.fade(ticks) }
            bundle(drawn.map { it.looks })
        }

        override fun remove() = player.connection.send(ClientboundRemoveEntitiesPacket(*drawn.map { it.id }.toIntArray()))
    }

    private fun send(blocks: List<Pair<Long, BlockState>>) = bundle(blocks.map { [cell, state] -> ClientboundBlockUpdatePacket(at(cell), state) })

    // The client takes a bundle in one frame
    private fun bundle(packets: List<Packet<in ClientGamePacketListener>>) {
        for (part in packets.chunked(BundlerInfo.BUNDLE_SIZE_LIMIT - 1)) player.connection.send(ClientboundBundlePacket(part))
    }

    private fun at(cell: Long) = BlockPos(unpackCellX(cell), unpackCellY(cell), unpackCellZ(cell))
}
