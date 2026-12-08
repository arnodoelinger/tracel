package com.tracel.plugin.listener.support.cell

import com.tracel.annotations.Unstable
import com.tracel.plugin.util.concurrent.ExpiringMap
import org.bukkit.block.Block
import java.util.*

/**
 * Whose water or lava is flowing here: poured from a bucket, let out of a broken block,
 * passed on as it spreads.
 */
@Unstable
internal object FluidCell {
    private const val TTL_MS = 30_000L
    private const val BAND_SHIFT = 3

    private val byCell = ExpiringMap<Cell, UUID>(TTL_MS)

    private data class Cell(val world: UUID, val x: Int, val band: Int, val z: Int)

    fun rememberAround(player: UUID, block: Block, radius: Int, refresh: Boolean = true) {
        val world = block.world.uid
        val band = block.y shr BAND_SHIFT
        for (dx in -radius..radius) {
            for (dz in -radius..radius) {
                for (b in band - 1..band + 1) {
                    val cell = Cell(world, block.x + dx, b, block.z + dz)
                    if (refresh) byCell.put(cell, player) else byCell.putIfAbsent(cell, player)
                }
            }
        }
    }

    fun playerAt(block: Block): UUID? = byCell[Cell(block.world.uid, block.x, block.y shr BAND_SHIFT, block.z)]
}
