package com.tracel.engine.rollback.composer.writing

import com.tracel.engine.common.CellSet
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.world.Rules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * What goes around every write: fluids hold still while it lasts, and what was written
 * comes to life once it is over.
 */
internal class WorldWriting(
    private val structure: Structures,
    private val rules: Rules,
    private val scope: CoroutineScope,
) {
    /**
     * Runs [work], which writes [steps] and says what of them it wrote.
     *
     * Waking that takes its own time, and nothing waits for it.
     */
    suspend fun <T> of(steps: List<StructureStep>, work: suspend (Written) -> T): T {
        val written = Written()
        var held: Map<WorldId, CellSet>? = null
        val result = structure.holdingFluids(steps) { cells ->
            held = cells
            work(written)
        }
        structure.letGoOfArea()

        val done = Joined.of(written.steps)
        val cells = held.takeIf { done.size == steps.size }
        scope.launch { structure.settleFluids(done, written.asItStood, cells) }
        wakeRedstone(done)
        return result
    }

    private fun wakeRedstone(done: List<StructureStep>) {
        val cells = done.parts().asSequence()
            .filter { it !is PackedBlocks || it.targetShapes().any(rules::isRedstone) }
            .flatten()
            .filter { it is StructureStep.SetBlock && rules.isRedstone(it.target) }
            .map { it.at }
            .toList()
        if (cells.isNotEmpty()) scope.launch { structure.wakeRedstone(cells.asSequence()) }
    }
}
