package com.tracel.engine.model.world

/**
 * A box of world coordinates, ends included.
 */
public data class Box(
    public val minX: Int = Int.MIN_VALUE,
    public val maxX: Int = Int.MAX_VALUE,
    public val minY: Int = Int.MIN_VALUE,
    public val maxY: Int = Int.MAX_VALUE,
    public val minZ: Int = Int.MIN_VALUE,
    public val maxZ: Int = Int.MAX_VALUE,
) {
    /**
     * Whether the coordinate ([x], [y], [z]) lies inside.
     */
    public fun contains(x: Int, y: Int, z: Int): Boolean = x in minX..maxX && y in minY..maxY && z in minZ..maxZ

    /**
     * Whether any cell of this box lies in [other] too.
     */
    public fun overlaps(other: Box): Boolean =
        minX <= other.maxX && other.minX <= maxX &&
                minY <= other.maxY && other.minY <= maxY &&
                minZ <= other.maxZ && other.minZ <= maxZ

    /**
     * Whether all of this box lies in [outer].
     */
    public fun within(outer: Box): Boolean =
        minX >= outer.minX && maxX <= outer.maxX &&
                minY >= outer.minY && maxY <= outer.maxY &&
                minZ >= outer.minZ && maxZ <= outer.maxZ

    companion {
        public val box: Box = Box()
    }
}
