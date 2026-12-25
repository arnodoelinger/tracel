package com.tracel.platform.common.rollback.structure

import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.eachBlock
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.rollback.block.blockAt
import com.tracel.platform.common.rollback.block.property
import com.tracel.platform.common.rollback.block.with
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.structuralPartnerOf

private val String.isChest: Boolean get() = property("facing") != null && property("type") in HALVES
private val String.isHalf: Boolean get() = isChest && property("type") != "single"
private val HALVES = setOf("single", "left", "right")

/**
 * Makes a single chest of every half whose other half [applied] took away.
 */
internal suspend fun unpairChests(world: LiveWorld, applied: List<StructureStep>, pause: suspend () -> Unit) {
    for (part in applied.parts()) {
        pause()
        if (part is PackedBlocks && part.expectedShapes().none { it.data.value.isHalf }) continue
        part.eachBlock { _, x, y, z, target, expected ->
            pause()
            val was = expected.data.value
            if (!was.isHalf || target.data.value.isChest) return@eachBlock
            val partner = structuralPartnerOf(BlockPos(world.id, x, y, z), expected) ?: return@eachBlock
            val data = world.blockAt(partner).data
            if (!data.isHalf || data.property("facing") != was.property("facing")) return@eachBlock
            world.paint(partner.x, partner.y, partner.z, data.with("type", "single"))
        }
    }
}
