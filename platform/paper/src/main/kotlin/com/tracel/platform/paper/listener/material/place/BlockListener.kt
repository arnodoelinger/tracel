package com.tracel.platform.paper.listener.material.place

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import com.tracel.annotations.Observes
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.paper.bukkit.bridge.block.spot
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.bukkit.ledger.cargoTotals
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.fluid.holdsFreeFluid
import com.tracel.platform.paper.cartridges.nature.isMeltingIcicle
import com.tracel.platform.paper.listener.TracelListener
import io.papermc.paper.event.block.BlockBreakBlockEvent
import org.bukkit.block.Block
import org.bukkit.block.ShulkerBox
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.LeavesDecayEvent
import java.util.*

/**
 * Block changes listener.
 */
class BlockListener(capture: EventCapture, private val placed: PlacedCapture) : TracelListener(capture) {
    /**
     * Block place.
     */
    @Observes
    fun onPlace(event: BlockPlaceEvent) {
        // An axe on a log and a flint on a stone end up here too
        if (event.itemInHand.type.asItemType()?.hasBlockType() != true) return
        val block = event.blockPlaced
        placed.placed(
            player = event.player.pockets(),
            item = event.itemInHand.toItemKey(),
            at = block.toBlockPos(),
            carried = if (block.state is ShulkerBox) block.cargoTotals().orEmpty() else emptyMap(),
        )
    }

    /**
     * Block break.
     */
    @Observes
    fun onBreak(event: BlockBreakEvent) = placed.broken(event.player.pockets(), event.block.toBlockPos())

    /**
     * Same material half as [onBreak] for piston / water.
     *
     * Cargo must leave through the correlator or it mints on the floor.
     */
    @Observes(ignoreCancelled = false)
    fun onBreakBlock(event: BlockBreakBlockEvent) {
        val block = event.block
        fell(block, FluidCell.ownerOf(event.source.spot()) ?: FluidCell.ownerOf(block.spot()))
    }

    /**
     * Shape already logged decay.
     */
    @Observes
    fun onLeavesDecay(event: LeavesDecayEvent) {
        placed.fell(event.block.toBlockPos())
    }

    /**
     * A block that went because what held it did: e.g. a torch off a broken wall, the rest of a cactus,
     * the crop on trampled farmland.
     */
    @Observes
    fun onDestroy(event: BlockDestroyEvent) {
        if (!event.willDrop()) return
        val block = event.block
        val by = if (block.isMeltingIcicle()) null
        else TouchCell.causeOf(block.spot()) ?: FluidCell.ownerOf(block.spot()).takeIf { block.holdsFreeFluid() }
        fell(block, by)
    }

    private fun fell(block: Block, by: UUID?) =
        placed.fell(block.toBlockPos(), by, chest = block.takeIf { it.cargoSlots() != null }?.toHolderId())
}
