package com.tracel.platform.common.rollback.world

import kotlin.math.floor

private const val INSET = 1.0E-3

/**
 * A box in a world, or in a block.
 */
public data class Box(
    public val minX: Double,
    public val minY: Double,
    public val minZ: Double,
    public val maxX: Double,
    public val maxY: Double,
    public val maxZ: Double,
) {
    public fun overlaps(other: Box): Boolean =
        minX < other.maxX && maxX > other.minX && minY < other.maxY && maxY > other.minY && minZ < other.maxZ && maxZ > other.minZ

    public fun shifted(x: Double, y: Double, z: Double): Box = Box(minX + x, minY + y, minZ + z, maxX + x, maxY + y, maxZ + z)

    /**
     * Every block it is in, not only touches.
     */
    public inline fun eachCell(visit: (x: Int, y: Int, z: Int) -> Unit) {
        for (x in cells(minX, maxX)) for (y in cells(minY, maxY)) for (z in cells(minZ, maxZ)) visit(x, y, z)
    }

    @PublishedApi
    internal fun cells(from: Double, to: Double): IntRange = floor(from + INSET).toInt()..floor(to - INSET).toInt()

    companion {
        public fun around(x: Double, y: Double, z: Double, reach: Double): Box =
            Box(x - reach, y - reach, z - reach, x + reach, y + reach, z + reach)

        public fun ofBlock(x: Int, y: Int, z: Int): Box =
            Box(x.toDouble(), y.toDouble(), z.toDouble(), x + 1.0, y + 1.0, z + 1.0)
    }
}
