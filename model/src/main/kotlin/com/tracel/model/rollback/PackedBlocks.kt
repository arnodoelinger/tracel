package com.tracel.model.rollback

import com.tracel.model.world.BlockPos
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packInTile

public class PackedBlocks(
    public val world: WorldId,
    public val tileX: Int,
    public val tileZ: Int,
    public val shapes: List<BlockShape>,
    private val cells: IntArray,
    private val targets: IntArray,
    private val expecteds: IntArray,
    private val from: Int = 0,
    override val size: Int = cells.size,
) : AbstractList<StructureStep.SetBlock>(), RandomAccess {
    public fun x(index: Int): Int = (tileX shl TILE_SHIFT) or (cells[from + index] and 15)

    public fun y(index: Int): Int = cells[from + index] shr 8

    public fun z(index: Int): Int = (tileZ shl TILE_SHIFT) or (cells[from + index] ushr 4 and 15)

    public fun cell(index: Int): Int = cells[from + index]

    public fun targetSlot(index: Int): Int = targets[from + index]

    public fun expectedSlot(index: Int): Int = expecteds[from + index]

    public fun target(index: Int): BlockShape = shapes[targets[from + index]]

    public fun expected(index: Int): BlockShape = shapes[expecteds[from + index]]

    public fun at(index: Int): BlockPos = BlockPos(world, x(index), y(index), z(index))

    public fun holds(x: Int, y: Int, z: Int): Boolean =
        x shr TILE_SHIFT == tileX && z shr TILE_SHIFT == tileZ &&
                cells.binarySearch(packInTile(x, y, z), from, from + size) >= 0

    public fun holdsAny(of: Set<BlockPos>): Boolean =
        if (of.size > size) any { it.at in of } else of.any { (val world1 = world, val x, val y, val z) ->
            world1 == world && holds(
                x,
                y,
                z
            ) }

    /**
     * Whether some block here is inside this box.
     */
    public fun holdsAny(xs: IntRange, ys: IntRange, zs: IntRange): Boolean {
        if (isEmpty()) return false
        if (tileX !in (xs.first shr TILE_SHIFT)..(xs.last shr TILE_SHIFT)) return false
        if (tileZ !in (zs.first shr TILE_SHIFT)..(zs.last shr TILE_SHIFT)) return false

        val heights = maxOf(ys.first, y(0))..minOf(ys.last, y(size - 1))
        return heights.any { y -> xs.any { x -> zs.any { z -> holds(x, y, z) } } }
    }

    /**
     * Every shape some block here is to become.
     */
    public fun targetShapes(): List<BlockShape> = used(targets)

    /**
     * Every shape some block here is expected to have.
     */
    public fun expectedShapes(): List<BlockShape> = used(expecteds)

    /**
     * The blocks whose target passes [keep]: these very ones if all do.
     */
    public fun where(keep: (BlockShape) -> Boolean): PackedBlocks {
        val kept = BooleanArray(shapes.size) { keep(shapes[it]) }
        return only { kept[targets[it]] }
    }

    /**
     * The blocks whose index passes [keep]: these very ones if all do.
     */
    public fun pick(keep: (Int) -> Boolean): PackedBlocks = only { keep(it - from) }

    /**
     * The blocks that are not in [places]: these very ones if none is.
     */
    public fun without(places: Set<BlockPos>): PackedBlocks =
        if (holdsAny(places)) only { at(it - from) !in places } else this

    /**
     * The same blocks with every target put through [change].
     */
    public fun withTargets(change: (BlockShape) -> BlockShape): PackedBlocks {
        val changed = shapes.map(change)
        if (shapes.indices.all { changed[it] === shapes[it] }) return this
        return PackedBlocks(
            world = world,
            tileX = tileX,
            tileZ = tileZ,
            shapes = shapes + changed,
            cells = cells,
            targets = IntArray(targets.size) { targets[it] + shapes.size },
            expecteds = expecteds,
            from = from,
            size = size,
        )
    }

    /**
     * The blocks that take these back.
     */
    public fun inverse(): PackedBlocks = PackedBlocks(
        world = world,
        tileX = tileX,
        tileZ = tileZ,
        shapes = shapes,
        cells = cells,
        targets = expecteds,
        expecteds = targets,
        from = from,
        size = size,
    )

    /**
     * These blocks and [other], of the same tile, as one.
     */
    public fun with(other: PackedBlocks): PackedBlocks = when {
        other.isEmpty() -> this
        isEmpty() -> other
        else -> of(this + other)
    }

    @Suppress("ReplaceManualRangeWithIndicesCalls")
    override fun get(index: Int): StructureStep.SetBlock {
        if (index !in 0..<size) throw IndexOutOfBoundsException("$index of $size")
        return StructureStep.SetBlock(at(index), target(index), expected(index))
    }

    override fun subList(fromIndex: Int, toIndex: Int): List<StructureStep.SetBlock> {
        if (fromIndex < 0 || toIndex > size || fromIndex > toIndex) throw IndexOutOfBoundsException("$fromIndex..$toIndex of $size")
        return PackedBlocks(
            world = world,
            tileX = tileX,
            tileZ = tileZ,
            shapes = shapes,
            cells = cells,
            targets = targets,
            expecteds = expecteds,
            from = from + fromIndex,
            size = toIndex - fromIndex,
        )
    }

    private inline fun only(keep: (Int) -> Boolean): PackedBlocks {
        val n = (from until from + size).count(keep)
        if (n == size) return this
        val some = PackedBlocks(
            world = world,
            tileX = tileX,
            tileZ = tileZ,
            shapes = shapes,
            cells = IntArray(n),
            targets = IntArray(n),
            expecteds = IntArray(n),
        )
        var at = 0
        for (i in from until from + size) {
            if (!keep(i)) continue
            some.cells[at] = cells[i]
            some.targets[at] = targets[i]
            some.expecteds[at] = expecteds[i]
            at++
        }
        return some
    }

    private fun used(slots: IntArray): List<BlockShape> {
        val seen = BooleanArray(shapes.size)
        for (i in from until from + size) seen[slots[i]] = true
        return shapes.filterIndexed { slot, _ -> seen[slot] }
    }

    companion {
        public fun of(steps: List<StructureStep.SetBlock>): PackedBlocks {
            val sorted = steps.sortedBy { packInTile(it.at.x, it.at.y, it.at.z) }
            val slots = LinkedHashMap<BlockShape, Int>()
            fun slotOf(shape: BlockShape) = slots.getOrPut(shape) { slots.size }
            (val world, val x, val z) = steps.first().at
            val targets = IntArray(steps.size) { slotOf(sorted[it].target) }
            val expecteds = IntArray(steps.size) { slotOf(sorted[it].expected) }
            return PackedBlocks(
                world = world,
                tileX = x shr TILE_SHIFT,
                tileZ = z shr TILE_SHIFT,
                shapes = slots.keys.toList(),
                cells = IntArray(steps.size) { i -> sorted[i].at.let { (val x1 = x, val y, val z1 = z) ->
                    packInTile(
                        x1,
                        y,
                        z1
                    ) } },
                targets = targets,
                expecteds = expecteds,
            )
        }
    }
}

/**
 * The tiles among these steps.
 */
public fun List<StructureStep>.packed(): List<PackedBlocks> = parts().filterIsInstance<PackedBlocks>()

/**
 * The steps that are not in a tile.
 */
public fun List<StructureStep>.loose(): List<StructureStep> = Joined.of(parts().filter { it !is PackedBlocks })

/**
 * The steps that take these back, in the same order.
 */
public fun List<StructureStep>.inverse(): List<StructureStep> =
    Joined.of(parts().map { part -> if (part is PackedBlocks) part.inverse() else part.map { it.inverse() } })

/**
 * Goes over the blocks among these steps, in order. No step is made for one in a tile.
 */
@Suppress("ReplaceManualRangeWithIndicesCalls")
public inline fun List<StructureStep>.eachBlock(
    visit: (world: WorldId, x: Int, y: Int, z: Int, target: BlockShape, expected: BlockShape) -> Unit,
) {
    for (part in parts()) {
        if (part is PackedBlocks) {
            for (i in 0 until part.size) {
                visit(part.world, part.x(i), part.y(i), part.z(i), part.target(i), part.expected(i))
            }
        } else for (step in part) {
            if (step is StructureStep.SetBlock) {
                visit(step.at.world, step.at.x, step.at.y, step.at.z, step.target, step.expected)
            }
        }
    }
}

/**
 * Goes over the places of these steps, in order.
 */
@Suppress("ReplaceManualRangeWithIndicesCalls")
public inline fun List<StructureStep>.eachPlace(visit: (world: WorldId, x: Int, y: Int, z: Int) -> Unit) {
    for (part in parts()) {
        if (part is PackedBlocks) {
            for (i in 0 until part.size) visit(part.world, part.x(i), part.y(i), part.z(i))
        } else for (step in part) {
            visit(step.at.world, step.at.x, step.at.y, step.at.z)
        }
    }
}

/**
 * Goes over the places of these steps, in order, a chunk section at a time.
 */
@Suppress("ReplaceManualRangeWithIndicesCalls")
public inline fun List<StructureStep>.eachCell(
    open: (world: WorldId, x: Int, y: Int, z: Int) -> Unit,
    visit: (cell: Int) -> Unit,
) {
    for (part in parts()) {
        if (part is PackedBlocks) {
            var height = Int.MIN_VALUE
            for (i in 0 until part.size) {
                val cell = part.cell(i)
                if (cell shr 12 != height) {
                    height = cell shr 12
                    open(part.world, part.tileX, height, part.tileZ)
                }
                visit(cell and 0xFFF)
            }
        } else {
            var last: BlockPos? = null
            for (step in part) {
                val at = step.at
                if (last == null || !at.sameSection(last)) open(at.world, at.x shr 4, at.y shr 4, at.z shr 4)
                last = at
                visit(packInTile(at.x, at.y and 15, at.z))
            }
        }
    }
}

@PublishedApi
internal fun BlockPos.sameSection(other: BlockPos): Boolean =
    world == other.world && x shr 4 == other.x shr 4 && y shr 4 == other.y shr 4 && z shr 4 == other.z shr 4
