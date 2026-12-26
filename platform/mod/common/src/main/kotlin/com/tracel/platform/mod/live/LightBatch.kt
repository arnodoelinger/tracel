package com.tracel.platform.mod.live

import com.tracel.platform.game.cell
import net.minecraft.core.BlockPos
import java.util.function.Consumer

/**
 * Many blocks of the chunk ([cx], [cz]) that pass for one, so that the light engine
 * gets one task for all of them.
 */
internal class LightBatch(
    private val cx: Int,
    private val cz: Int,
    private val cells: IntArray,
) : BlockPos(cx shl 4, 0, cz shl 4) {
    fun each(check: Consumer<BlockPos>) {
        val at = MutableBlockPos()
        for (cell in cells) check.accept(at.set((cx shl 4) + (cell and 15), cell shr 8, (cz shl 4) + (cell shr 4 and 15)))
    }
}
