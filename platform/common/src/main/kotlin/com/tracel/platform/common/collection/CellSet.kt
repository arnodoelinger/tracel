package com.tracel.platform.common.collection

import com.tracel.model.world.packCell

/**
 * A set of `packCell` keys.
 */
public class CellSet {
    private var cubes = LongArray(64)
    private var words = LongArray(64)
    private var used = 0

    public operator fun contains(cell: Long): Boolean = words[slotOf(cell and CUBE)] and bitOf(cell) != 0L

    public operator fun plusAssign(cell: Long) {
        val cube = cell and CUBE
        var slot = slotOf(cube)
        if (words[slot] == 0L) {
            if (++used * 2 > words.size) {
                grow()
                slot = slotOf(cube)
            }
            cubes[slot] = cube
        }
        words[slot] = words[slot] or bitOf(cell)
    }

    /**
     * Whether all six cells around this one are here.
     */
    public fun surrounds(x: Int, y: Int, z: Int): Boolean =
        packCell(x - 1, y, z) in this && packCell(x + 1, y, z) in this &&
                packCell(x, y, z - 1) in this && packCell(x, y, z + 1) in this &&
                packCell(x, y - 1, z) in this && packCell(x, y + 1, z) in this

    private fun slotOf(cube: Long): Int {
        val mask = words.size - 1
        var h = cube * -7046029254386353131L
        h = h xor (h ushr 29)
        var slot = (h xor (h ushr 32)).toInt() and mask
        while (words[slot] != 0L && cubes[slot] != cube) slot = (slot + 1) and mask
        return slot
    }

    private fun grow() {
        val oldCubes = cubes
        val oldWords = words
        cubes = LongArray(oldWords.size * 2)
        words = LongArray(oldWords.size * 2)
        for (i in oldWords.indices) {
            if (oldWords[i] == 0L) continue
            val slot = slotOf(oldCubes[i])
            cubes[slot] = oldCubes[i]
            words[slot] = oldWords[i]
        }
    }

    private fun bitOf(cell: Long): Long =
        1L shl ((cell ushr 38 and 3 shl 4) or (cell ushr 12 and 3 shl 2) or (cell and 3)).toInt()

    private companion object {
        const val CUBE = ((3L shl 38) or (3L shl 12) or 3L).inv()
    }
}
