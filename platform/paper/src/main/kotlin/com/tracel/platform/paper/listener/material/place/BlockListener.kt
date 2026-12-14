package com.tracel.platform.paper.listener.material.place

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import com.tracel.annotations.Observes
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.cartridges.fluid.holdsFreeFluid
import com.tracel.platform.paper.cartridges.nature.isMeltingIcicle
import com.tracel.platform.paper.bukkit.ledger.snapshot
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.bridge.block.toPlacedBlockId
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.bukkit.item.toItemTotals
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.cell.FluidCell
import com.tracel.platform.paper.listener.support.cell.TouchCell
import com.tracel.platform.paper.listener.support.cell.ReleasedCell
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.flow.CREATIVE_SINK
import com.tracel.platform.paper.listener.support.flow.CREATIVE_SOURCE
import com.tracel.platform.paper.listener.support.flow.causeOr
import com.tracel.platform.paper.listener.support.flow.isLedgeredHolder
import com.tracel.platform.paper.services.TracelServices
import io.papermc.paper.event.block.BlockBreakBlockEvent
import org.bukkit.block.Block
import org.bukkit.block.ShulkerBox
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.LeavesDecayEvent
import java.util.UUID

/**
 * Block changes listener.
 */
class BlockListener(services: TracelServices) : TracelListener(services) {
    /**
     * Block place.
     */
    @Observes
    fun onPlace(event: BlockPlaceEvent) {
        val itemKey = event.itemInHand.toItemKey()
        val playerHolder = HolderId.Player(event.player.uniqueId)
        val placedHolder = event.blockPlaced.toPlacedBlockId()

        val ledgered = event.player.isLedgeredHolder()
        if (ledgered) material.adjust(playerHolder, itemKey, -1L)

        material.moved(
            cause = CauseKind.PLAYER_ACTION,
            causedBy = playerHolder,
            itemKey = itemKey,
            from = if (ledgered) playerHolder else CREATIVE_SOURCE,
            to = placedHolder,
            quantity = 1L,
        )

        val placed = event.blockPlaced
        if (placed.state is ShulkerBox) {
            val carried = placed.cargoSlots()?.snapshot()?.toItemTotals().orEmpty()
            if (carried.isNotEmpty()) {
                material.seedOnOpen(
                    placed.toHolderId(),
                    carried,
                    placed.toBlockPos(),
                    cause = CauseKind.PLAYER_ACTION,
                    causedBy = playerHolder,
                )
            }
        }
    }

    /**
     * Block break.
     */
    @Observes
    fun onBreak(event: BlockBreakEvent) {
        val block = event.block
        val placedHolder = block.toPlacedBlockId()
        val causedBy = HolderId.Player(event.player.uniqueId)
        val epochMillis = System.currentTimeMillis()

        if (!event.player.isLedgeredHolder()) {
            material.released(
                cause = CauseKind.BLOCK_BREAK,
                causedBy = causedBy,
                from = placedHolder,
                to = CREATIVE_SINK,
                epochMillis = epochMillis
            )
            return
        }

        ReleasedCell.claim(block)
        material.releasing(
            releases = listOf(BlockRelease(placedHolder, block)),
            cause = CauseKind.BLOCK_BREAK,
            causedBy = causedBy,
            epochMillis = epochMillis
        )
    }

    /**
     * Same material half as [onBreak] for piston / water.
     *
     * Cargo must leave through the correlator or it mints on the floor.
     */
    @Observes(ignoreCancelled = false)
    fun onBreakBlock(event: BlockBreakBlockEvent) {
        val block = event.block
        if (!ReleasedCell.claim(block)) return
        releaseBlock(block, FluidCell.ownerOf(event.source) ?: FluidCell.ownerOf(block))
    }

    /**
     * Shape already logged decay.
     */
    @Observes
    fun onLeavesDecay(event: LeavesDecayEvent) {
        val block = event.block
        ReleasedCell.claim(block)
        material.releasing(
            releases = listOf(BlockRelease(block.toPlacedBlockId(), block)),
            cause = CauseKind.NATURAL,
            causedBy = null,
            at = block.toBlockPos(),
        )
    }

    /**
     * A block that went because what held it did: e.g. a torch off a broken wall, the rest of a cactus,
     * the crop on trampled farmland.
     */
    @Observes
    fun onDestroy(event: BlockDestroyEvent) {
        if (!event.willDrop()) return
        val block = event.block
        if (!ReleasedCell.claim(block)) return
        val by = if (block.isMeltingIcicle()) null
        else TouchCell.causeOf(block) ?: FluidCell.ownerOf(block).takeIf { block.holdsFreeFluid() }
        releaseBlock(block, by)
    }

    private fun releaseBlock(block: Block, by: UUID?) {
        val releases = mutableListOf(BlockRelease(block.toPlacedBlockId(), block))
        if (block.cargoSlots() != null) releases += BlockRelease(block.toHolderId(), block)
        material.releasing(
            releases = releases,
            cause = causeOr(by, CauseKind.NATURAL),
            causedBy = by?.let(HolderId::Player),
            at = block.toBlockPos(),
        )
    }
}
