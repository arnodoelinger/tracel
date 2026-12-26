package com.tracel.platform.paper.bukkit.live

import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.bridge.block.applyTo
import com.tracel.platform.paper.bukkit.bridge.block.mayHaveTile
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.inventory.BREWING_FUEL_CHARGES
import com.tracel.platform.paper.bukkit.ledger.CargoSurfaces
import com.tracel.platform.paper.bukkit.ledger.resyncCargo
import com.tracel.platform.paper.bukkit.server.BlockDangers
import com.tracel.platform.paper.cartridges.fluid.holdsFreeFluid
import com.tracel.platform.paper.cartridges.hazard.keepsFire
import com.tracel.platform.paper.cartridges.mechanics.ticksOnly
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.BrewingStand
import org.bukkit.block.Chest
import org.bukkit.util.BoundingBox

/**
 * A `Bukkit` block for a restore.
 */
internal class PaperLiveBlock(private val block: Block) : LiveBlock {
    override val data: String get() = block.blockData.asString
    override val shape: BlockShape get() = block.toShape()
    override val hasTile: Boolean get() = block.mayHaveTile()
    override val onlyTicks: Boolean get() = block.ticksOnly()
    override val keepsFire: Boolean get() = block.keepsFire()
    override val hurts: Boolean get() = BlockDangers.hurts(block)
    override val letsThrough: Boolean get() = block.isPassable
    override val boxes: List<Box> get() = block.collisionShape.boundingBoxes.map { it.box }
    override val slots: Slots? get() = state.let { state -> CargoSurfaces.of(state)?.let { BlockSlots(state, it) } }
    override val wholeSlots: Slots? get() = (state as? Chest)?.let { HeldSlots(it.inventory) } ?: slots
    private val state: BlockState get() = block.getState(false)

    override fun bears(data: String): Boolean = BlockDataCache.of(data)?.isSupported(block) ?: true

    override fun put(data: String, physics: Boolean) {
        BlockShape(BlockDataKey(data)).applyTo(block, physics)
    }

    override fun put(shape: BlockShape) = shape.applyTo(block)

    override fun showSlots() {
        block.resyncCargo()
        val stand = state as? BrewingStand ?: return
        // It would eat one of what the ledger just gave back
        if (stand.fuelLevel == 0 && stand.inventory.fuel?.type?.let(Tag.ITEMS_BREWING_FUEL::isTagged) == true) {
            stand.fuelLevel = BREWING_FUEL_CHARGES
        }
    }

    override fun tick() = block.tick()

    override fun tickFluid() {
        if (block.holdsFreeFluid()) block.fluidTick()
    }
}

internal val BoundingBox.box: Box get() = Box(minX, minY, minZ, maxX, maxY, maxZ)
