package com.tracel.platform.common.scrub

import com.tracel.engine.model.world.packCell
import com.tracel.engine.model.world.unpackCellX
import com.tracel.engine.model.world.unpackCellY
import com.tracel.engine.model.world.unpackCellZ
import com.tracel.platform.common.util.collection.LongHashSet

/**
 * The edges of a pile of blocks, the way a structure block draws its box:
 * only where the shape sticks out, never between two blocks that lie side by side,
 * and never in a crease where one part rests against another, so a block on a platform grows out of it.
 */
public object Outline {
    /**
     * A straight line of [length] blocks from the corner ([x], [y], [z]) along [axis].
     */
    public class Line internal constructor(internal val axis: Axis, public val x: Int, public val y: Int, public val z: Int, public val length: Int) {
        /**
         * How far it goes along X.
         */
        public val dx: Int get() = if (axis == Axis.X) length else 0

        /**
         * How far it goes along Y.
         */
        public val dy: Int get() = if (axis == Axis.Y) length else 0

        /**
         * How far it goes along Z.
         */
        public val dz: Int get() = if (axis == Axis.Z) length else 0
    }

    /**
     * Line axis.
     */
    internal enum class Axis { X, Y, Z }

    /**
     * The lines around the packed [blocks], each as long as it can be.
     */
    internal fun of(blocks: Collection<Long>): List<Line> {
        val solid = LongHashSet(blocks.size)
        for (pos in blocks) solid.add(pos)
        val lines = ArrayList<Line>()
        for (axis in Axis.entries) {
            val edges = LongHashSet(blocks.size)
            val checked = LongHashSet(blocks.size * 2)
            solid.forEach { pos ->
                val x = unpackCellX(pos)
                val y = unpackCellY(pos)
                val z = unpackCellZ(pos)
                // The four edges of this block that run along the axis
                for (a in 0..1) for (b in 0..1) {
                    val corner = when (axis) {
                        Axis.X -> packCell(x, y + a, z + b)
                        Axis.Y -> packCell(x + a, y, z + b)
                        Axis.Z -> packCell(x + a, y + b, z)
                    }
                    if (checked.add(corner) && bends(solid, axis, corner)) edges.add(corner)
                }
            }
            edges.forEach { start ->
                if (before(start, axis) in edges) return@forEach
                var length = 1
                var next = after(start, axis)
                while (next in edges) {
                    length++
                    next = after(next, axis)
                }
                lines += Line(axis, unpackCellX(start), unpackCellY(start), unpackCellZ(start), length)
            }
        }
        return lines
    }

    // Of the four blocks around an edge, an edge is drawn where one is solid, or two that only touch at a corner
    private fun bends(solid: LongHashSet, axis: Axis, edge: Long): Boolean {
        val x = unpackCellX(edge)
        val y = unpackCellY(edge)
        val z = unpackCellZ(edge)
        fun at(a: Int, b: Int): Boolean = packCell(
            when (axis) {
                Axis.X -> x
                Axis.Y -> x - 1 + a
                Axis.Z -> x - 1 + a
            },
            when (axis) {
                Axis.X -> y - 1 + a
                Axis.Y -> y
                Axis.Z -> y - 1 + b
            },
            when (axis) {
                Axis.X -> z - 1 + b
                Axis.Y -> z - 1 + b
                Axis.Z -> z
            },
        ) in solid

        val a = at(0, 0)
        val b = at(1, 0)
        val c = at(0, 1)
        val d = at(1, 1)
        val count = (if (a) 1 else 0) + (if (b) 1 else 0) + (if (c) 1 else 0) + (if (d) 1 else 0)
        return when (count) {
            1 -> true
            2 -> a == d
            else -> false
        }
    }

    private fun before(edge: Long, axis: Axis): Long = step(edge, axis, -1)

    private fun after(edge: Long, axis: Axis): Long = step(edge, axis, 1)

    private fun step(edge: Long, axis: Axis, by: Int): Long = packCell(
        unpackCellX(edge) + if (axis == Axis.X) by else 0,
        unpackCellY(edge) + if (axis == Axis.Y) by else 0,
        unpackCellZ(edge) + if (axis == Axis.Z) by else 0,
    )
}
