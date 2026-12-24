package com.tracel.engine.rollback.structure.fluid

import com.tracel.engine.common.CellSet
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packCell

private const val SECTION_CELLS = 4096
private const val ALL = -1L

/**
 * The cells [steps] write blocks in, by world.
 */
public fun writtenCells(steps: List<StructureStep>): Map<WorldId, CellSet> {
    val byWorld = HashMap<WorldId, CellSet>()
    val cubes = LongArray(CellSet.SECTION_CUBES)
    for (part in steps.parts()) {
        if (part is PackedBlocks) {
            val cells = byWorld.getOrPut(part.world) { CellSet() }
            part.eachSection { y, from, until ->
                val whole = until - from == SECTION_CELLS
                cubes.fill(if (whole) ALL else 0L)
                if (!whole) for (i in from until until) {
                    val cell = part.cell(i)
                    val cube = CellSet.cubeOf(cell)
                    cubes[cube] = cubes[cube] or CellSet.cellOf(cell)
                }
                cells.addSection(part.tileX, y, part.tileZ, cubes)
            }
        } else for (step in part) {
            if (step is StructureStep.SetBlock) byWorld.getOrPut(step.at.world) { CellSet() } += packCell(step.at.x, step.at.y, step.at.z)
        }
    }
    return byWorld
}
