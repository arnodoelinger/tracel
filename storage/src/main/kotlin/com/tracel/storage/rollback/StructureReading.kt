package com.tracel.storage.rollback

import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.engine.model.world.packInTile
import com.tracel.storage.codec.Extras
import com.tracel.storage.codec.Rollback
import com.tracel.storage.codec.Section
import com.tracel.storage.codec.StructHead
import java.lang.foreign.MemorySegment

private const val FIRST_CELLS = 256

/**
 * The structure of a saved job, put back into tiles as its records are read in order.
 */
internal class StructureReading(
    private val createCount: Int,
    private val world: (Int) -> WorldId,
    private val blockData: (Int) -> BlockDataKey,
    private val entityType: (Int) -> EntityTypeKey,
) {
    private var parts = ArrayList<List<StructureStep>>()
    private var create: List<StructureStep>? = null
    private var steps = 0

    private var at: WorldId? = null
    private var tileX = 0
    private var tileZ = 0
    private var slots = HashMap<BlockShape, Int>()
    private var cells = IntArray(FIRST_CELLS)
    private var targets = IntArray(FIRST_CELLS)
    private var expecteds = IntArray(FIRST_CELLS)
    private var count = 0

    fun read(v: MemorySegment) {
        if (steps == createCount) endCreate()
        if (StructHead.kind[v] == Section.STRUCT) return readSection(Section.current(v, Section.STRUCT_TAIL))
        val step = Rollback.decodeStructureStep(v, world, blockData, entityType)
        steps++
        if (step !is StructureStep.SetBlock) {
            endTile()
            parts += listOf(step)
            return
        }
        (val pos = at, val target, val expected) = step
        open(pos.world, pos.x, pos.z)
        put(packInTile(pos.x, pos.y, pos.z), slotOf(target), slotOf(expected))
    }

    fun all(): Pair<List<StructureStep>, List<StructureStep>> {
        if (create == null) endCreate()
        endTile()
        return create.orEmpty() to Joined.of(parts)
    }

    private fun readSection(v: MemorySegment) {
        val tail = Section.STRUCT_TAIL
        val x = StructHead.x[v]
        val y = StructHead.y[v]
        val z = StructHead.z[v]
        val size = Section.count(v, tail)
        val slotAt = Section.slots(v, tail)
        val extras = Section.extrasAll(v, tail)
        open(world(StructHead.world[v]), x, z)
        val ids = Section.palette(v, tail)
        val plain = IntArray(ids.size) { slotOf(BlockShape(blockData(ids[it]))) }
        Section.forEachPosition(v, tail) { i, packed ->
            val cell = packInTile(x + Section.positionX(packed), y + Section.positionY(packed), z + Section.positionZ(packed))
            val more = extras?.get(i)
            if (more == null) put(cell, plain[slotAt[i]], plain[slotAt[size + i]])
            else put(
                cell,
                slotOf(BlockShape(blockData(ids[slotAt[i]]), Extras.decodeBlock(more.before))),
                slotOf(BlockShape(blockData(ids[slotAt[size + i]]), Extras.decodeBlock(more.after))),
            )
        }
        steps += size
    }

    private fun slotOf(shape: BlockShape): Int = slots.getOrPut(shape) { slots.size }

    private fun open(world: WorldId, x: Int, z: Int) {
        if (at == world && tileX == x shr TILE_SHIFT && tileZ == z shr TILE_SHIFT) return
        endTile()
        at = world
        tileX = x shr TILE_SHIFT
        tileZ = z shr TILE_SHIFT
    }

    private fun put(cell: Int, target: Int, expected: Int) {
        if (count > 0 && cell <= cells[count - 1]) seal()
        if (count == cells.size) {
            cells = cells.copyOf(count * 2)
            targets = targets.copyOf(count * 2)
            expecteds = expecteds.copyOf(count * 2)
        }
        cells[count] = cell
        targets[count] = target
        expecteds[count] = expected
        count++
    }

    private fun seal() {
        val here = at ?: return
        if (count == 0) return
        parts += PackedBlocks(
            world = here,
            tileX = tileX,
            tileZ = tileZ,
            shapes = slots.entries.sortedBy { it.value }.map { it.key },
            cells = cells.copyOf(count),
            targets = targets.copyOf(count),
            expecteds = expecteds.copyOf(count),
        )
        count = 0
    }

    private fun endTile() {
        seal()
        at = null
        slots = HashMap()
    }

    private fun endCreate() {
        if (create != null) return
        endTile()
        create = Joined.of(parts)
        parts = ArrayList()
    }
}
