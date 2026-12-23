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
        add(cell and CUBE, bitOf(cell))
    }

    public operator fun plusAssign(other: CellSet) {
        for (i in other.words.indices) if (other.words[i] != 0L) add(other.cubes[i], other.words[i])
    }

    /**
     * Adds [cubes] of the chunk section at [x], [y], [z].
     */
    public fun addSection(x: Int, y: Int, z: Int, cubes: LongArray) {
        eachCube(x, y, z) { cube, cx, cy, cz ->
            if (cubes[cube] != 0L) add(packCell(cx, cy, cz), cubes[cube])
        }
    }

    /**
     * Fills [into] with the cells of the chunk section at [x], [y], [z] that have all six cells around them here.
     */
    public fun surrounded(x: Int, y: Int, z: Int, into: LongArray) {
        eachCube(x, y, z) { cube, cx, cy, cz ->
            val here = cubeAt(cx, cy, cz)
            var all = ((here shl 1) and LOWEST.inv()) or (cubeAt(cx, cy - 4, cz) ushr 3 and LOWEST)
            all = all and (((here and LOWEST.inv()) ushr 1) or (cubeAt(cx, cy + 4, cz) and LOWEST shl 3))
            all = all and (((here and HIGH_Z.inv()) shl 4) or (cubeAt(cx, cy, cz - 4) ushr 12 and LOW_Z))
            all = all and (((here ushr 4) and HIGH_Z.inv()) or (cubeAt(cx, cy, cz + 4) and LOW_Z shl 12))
            all = all and ((here shl 16) or (cubeAt(cx - 4, cy, cz) ushr 48))
            all = all and ((here ushr 16) or (cubeAt(cx + 4, cy, cz) shl 48))
            into[cube] = all
        }
    }

    private fun cubeAt(x: Int, y: Int, z: Int): Long = words[slotOf(packCell(x, y, z))]

    private inline fun eachCube(x: Int, y: Int, z: Int, visit: (cube: Int, x: Int, y: Int, z: Int) -> Unit) {
        for (cube in 0 until SECTION_CUBES) {
            visit(cube, (x shl 4) + (cube and 3 shl 2), (y shl 4) + (cube shr 4 shl 2), (z shl 4) + (cube shr 2 and 3 shl 2))
        }
    }

    private fun add(cube: Long, cells: Long) {
        var slot = slotOf(cube)
        if (words[slot] == 0L) {
            if (++used * 2 > words.size) {
                grow()
                slot = slotOf(cube)
            }
            cubes[slot] = cube
        }
        words[slot] = words[slot] or cells
    }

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

    public companion object {
        public const val SECTION_CUBES: Int = 64

        private const val CUBE = ((3L shl 38) or (3L shl 12) or 3L).inv()

        private const val LOWEST = 0x1111_1111_1111_1111L
        private const val LOW_Z = 0x000F_000F_000F_000FL
        private const val HIGH_Z = LOW_Z shl 12

        public fun cubeOf(cell: Int): Int = (cell shr 10 and 3 shl 4) or (cell shr 6 and 3 shl 2) or (cell shr 2 and 3)

        public fun cellOf(cell: Int): Long = 1L shl ((cell and 3 shl 4) or (cell shr 4 and 3 shl 2) or (cell shr 8 and 3))
    }
}
