package com.tracel.platform.paper.bukkit.rollback.structure.block.write

import com.tracel.platform.paper.bukkit.rollback.structure.block.PalettePaste
import com.tracel.platform.paper.bukkit.rollback.structure.block.paint
import com.tracel.platform.paper.cartridges.fluid.BubbleMaker
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Levelled
import org.bukkit.block.data.type.BubbleColumn

internal fun PalettePaste.bubblesSettled(x: Int, y: Int, z: Int): Boolean {
    val above = material(read(x, y + 1, z) ?: return false)
    return above != Material.WATER && above != Material.BUBBLE_COLUMN
}

internal fun Block.wakeBubbles() {
    val drag = BubbleMaker.dragOf(type)
    var cell = getRelative(BlockFace.UP)
    while (cell.y < world.maxHeight) {
        val data = cell.blockData
        val source = (data as? Levelled)?.let { cell.type == Material.WATER && it.level == 0 } ?: false
        when {
            drag != null && (source || cell.type == Material.BUBBLE_COLUMN) ->
                cell.paint(
                    (Material.BUBBLE_COLUMN.createBlockData() as BubbleColumn).also { it.isDrag = drag },
                )

            drag == null && cell.type == Material.BUBBLE_COLUMN -> cell.paint(Material.WATER.createBlockData())

            else -> return
        }
        cell = cell.getRelative(BlockFace.UP)
    }
}
