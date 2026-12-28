package com.tracel.platform.game.server

import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.unpackCellX
import com.tracel.engine.model.world.unpackCellY
import com.tracel.engine.model.world.unpackCellZ
import com.tracel.platform.common.rollback.items.Stack
import com.tracel.platform.common.scrub.Outline
import com.tracel.platform.common.server.Viewer
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.live.native
import com.tracel.platform.game.worldId
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.protocol.BundlerInfo
import net.minecraft.network.protocol.Packet
import net.minecraft.network.protocol.game.ClientGamePacketListener
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket
import net.minecraft.network.protocol.game.ClientboundBundlePacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.SimpleContainer
import net.minecraft.world.SimpleMenuProvider
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.level.block.state.BlockState

private const val THICKNESS = 0.05f

/**
 * A player of this server, and what only they see.
 */
public abstract class GameViewer : Viewer {
    protected abstract val player: ServerPlayer

    override val world: WorldId get() = player.level().worldId
    override val ping: Int get() = player.connection.latency()
    override val heldSlot: Int get() = player.inventory.selectedSlot
    override val chunkX: Int get() = player.chunkPosition().x
    override val chunkZ: Int get() = player.chunkPosition().z

    override fun show(blocks: Map<Long, String>): Unit = send(blocks.mapNotNull { [cell, data] -> BlockStates.of(data)?.let { cell to it } })

    override fun open(
        title: String,
        things: List<Stack>,
        rows: Int,
        clicking: ((click: () -> Unit) -> Unit)?,
    ) {
        val shown = SimpleContainer(rows * ROW)
        things.forEachIndexed { slot, thing -> shown.setItem(slot, thing.native) }
        open(title) { id, inventory -> Showcase(id, inventory, shown, shown.containerSize, clicking) }
    }

    override fun open(
        title: String,
        owner: Viewer,
        stash: Boolean,
        clicking: (click: () -> Unit) -> Unit,
    ): Boolean {
        val whose = (owner as GameViewer).player
        if (!reaches(whose)) return false
        val shown = Belongings(whose, stash) { reaches(whose) }
        open(title) { id, inventory -> Showcase(id, inventory, shown, shown.open, clicking) }
        return true
    }

    /**
     * Whether what [other] has can be touched from the thread of this player.
     */
    protected open fun reaches(other: ServerPlayer): Boolean = !other.isRemoved

    /**
     * Whether the client has the chunk [cx], [cz].
     */
    protected abstract fun sees(cx: Int, cz: Int): Boolean

    /**
     * Shows [cells] as they are in [level]. A chunk that is not loaded comes fresh when it is.
     */
    protected fun showReal(level: ServerLevel, cells: Collection<Long>) {
        send(
            cells.mapNotNull {
                val chunk = level.chunkSource.getChunkNow(unpackCellX(it) shr 4, unpackCellZ(it) shr 4) ?: return@mapNotNull null
                it to chunk.getBlockState(at(it))
            },
        )
    }

    override fun draw(lines: List<Outline.Line>): Viewer.Drawing? {
        val drawn = lines.filter { sees(it.x shr 4, it.z shr 4) }.map { DisplayBeam(player.level(), it, THICKNESS) }
        if (drawn.isEmpty()) return null
        bundle(drawn.flatMap { listOf(it.appears, it.looks) })
        return Beams(drawn)
    }

    private inner class Beams(private val drawn: List<DisplayBeam>) : Viewer.Drawing {
        override fun fade(ticks: Int) {
            drawn.forEach { it.fade(ticks) }
            bundle(drawn.map { it.looks })
        }

        override fun remove() = player.connection.send(ClientboundRemoveEntitiesPacket(*drawn.map { it.id }.toIntArray()))
    }

    private fun open(title: String, menu: (id: Int, inventory: Inventory) -> Showcase) {
        val _ = player.openMenu(SimpleMenuProvider({ id, inventory, _ -> menu(id, inventory) }, Component.literal(title)))
    }

    private fun send(blocks: List<Pair<Long, BlockState>>) = bundle(blocks.map { [cell, state] -> ClientboundBlockUpdatePacket(at(cell), state) })

    // The client takes a bundle in one frame
    private fun bundle(packets: List<Packet<in ClientGamePacketListener>>) {
        for (part in packets.chunked(BundlerInfo.BUNDLE_SIZE_LIMIT - 1)) player.connection.send(ClientboundBundlePacket(part))
    }

    private fun at(cell: Long) = BlockPos(unpackCellX(cell), unpackCellY(cell), unpackCellZ(cell))
}
