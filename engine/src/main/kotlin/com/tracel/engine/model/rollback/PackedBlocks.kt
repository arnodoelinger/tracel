package com.tracel.engine.model.rollback

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.packInTile
import java.util.*
import kotlin.collections.AbstractList
import kotlin.collections.LinkedHashMap
import kotlin.collections.List
import kotlin.collections.RandomAccess
import kotlin.collections.Set
import kotlin.collections.all
import kotlin.collections.any
import kotlin.collections.binarySearch
import kotlin.collections.count
import kotlin.collections.filter
import kotlin.collections.filterIndexed
import kotlin.collections.filterIsInstance
import kotlin.collections.first
import kotlin.collections.getOrPut
import kotlin.collections.groupBy
import kotlin.collections.indices
import kotlin.collections.map
import kotlin.collections.orEmpty
import kotlin.collections.plus
import kotlin.collections.sortedBy
import kotlin.collections.toHashSet
import kotlin.collections.toList

@JvmExposeBoxed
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

    public fun sectionEnd(index: Int): Int {
        val next = (cell(index) shr 12) + 1 shl 12
        val at = cells.binarySearch(next, from + index, from + size)
        return (if (at < 0) at.inv() else at) - from
    }

    public inline fun eachSection(visit: (y: Int, from: Int, until: Int) -> Unit) {
        var from = 0
        while (from < size) {
            val until = sectionEnd(from)
            visit(cell(from) shr 12, from, until)
            from = until
        }
    }

    public fun at(index: Int): BlockPos = BlockPos(world, x(index), y(index), z(index))

    public fun holds(x: Int, y: Int, z: Int): Boolean =
        x shr TILE_SHIFT == tileX && z shr TILE_SHIFT == tileZ &&
                cells.binarySearch(packInTile(x, y, z), from, from + size) >= 0

    public fun has(step: StructureStep.SetBlock): Boolean {
        (val x, val y, val z) = step.at
        if (!holds(x, y, z)) return false
        val at = cells.binarySearch(packInTile(x, y, z), from, from + size)
        return shapes[targets[at]] == step.target && shapes[expecteds[at]] == step.expected
    }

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
     * How many blocks have a target that passes [test].
     */
    public fun countTargets(test: (BlockShape) -> Boolean): Int {
        val passes = BooleanArray(shapes.size) { test(shapes[it]) }
        return (from until from + size).count { passes[targets[it]] }
    }

    /**
     * The blocks whose index is in [kept]: these very ones if all are.
     */
    public fun pick(kept: BitSet): PackedBlocks {
        val n = kept.cardinality()
        return if (n == size) this else copyOf(n) { kept.nextSetBit(it) }
    }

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
        return copyOf(n) { index ->
            var i = index
            while (!keep(from + i)) i++
            i
        }
    }

    private inline fun copyOf(count: Int, next: (Int) -> Int): PackedBlocks {
        val some = PackedBlocks(
            world = world,
            tileX = tileX,
            tileZ = tileZ,
            shapes = shapes,
            cells = IntArray(count),
            targets = IntArray(count),
            expecteds = IntArray(count),
        )
        var index = 0
        for (at in 0 until count) {
            index = next(index)
            some.cells[at] = cells[from + index]
            some.targets[at] = targets[from + index]
            some.expecteds[at] = expecteds[from + index]
            index++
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
 * Whether these are the very steps of [planned], in whatever order.
 *
 * None of them may name a cell twice.
 */
public fun List<StructureStep>.sameAs(planned: List<StructureStep>): Boolean {
    if (size != planned.size) return false
    val apart = planned.loose().toHashSet()
    val rest = loose().filter { it !in apart }
    if (rest.isEmpty()) return true
    val tiles = planned.packed().groupBy { Triple(it.world, it.tileX, it.tileZ) }
    return rest.all { step ->
        step is StructureStep.SetBlock &&
                tiles[Triple(step.at.world, step.at.x shr TILE_SHIFT, step.at.z shr TILE_SHIFT)].orEmpty().any { it.has(step) }
    }
}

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
