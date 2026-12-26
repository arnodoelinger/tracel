package com.tracel.platform.common.scrub

import com.tracel.engine.model.world.chunkKeyX
import com.tracel.engine.model.world.chunkKeyZ
import com.tracel.engine.model.world.packCell
import com.tracel.engine.model.world.unpackCellX
import com.tracel.engine.model.world.unpackCellY
import com.tracel.engine.model.world.unpackCellZ

/**
 * The spot of a cell in its chunk, as an `Int` that is never negative.
 */
internal object InChunk {
    private const val FLOOR = 2048

    fun of(cell: Long): Int =
        ((unpackCellY(cell) + FLOOR) shl 8) or ((unpackCellX(cell) and 15) shl 4) or (unpackCellZ(cell) and 15)

    fun cell(chunk: Long, spot: Int): Long = packCell(
        (chunkKeyX(chunk) shl 4) + ((spot shr 4) and 15),
        (spot shr 8) - FLOOR,
        (chunkKeyZ(chunk) shl 4) + (spot and 15),
    )
}
