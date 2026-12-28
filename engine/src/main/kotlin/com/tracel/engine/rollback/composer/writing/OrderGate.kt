package com.tracel.engine.rollback.composer.writing

import com.tracel.engine.model.rollback.Refused
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.rollback.approval.Order
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.world.World

/**
 * What every [Order] goes through on its way into the world.
 */
internal class OrderGate(
    private val structure: Structures,
    private val material: Materials,
    private val live: World,
) {
    /**
     * Why [order] cannot be carried out at all, or `null` if it can.
     */
    fun refusal(order: Order): Refused? =
        structure.preflight(order.steps) as? Refused ?: material.preflight(order.deltas) as? Refused

    /**
     * Runs [work] while everyone in [order] holds still, and what they did until now is in the ledger.
     */
    suspend fun <T> holding(order: Order, work: suspend () -> T): T {
        // What is owed to a hull that does not come lands on the ground where it should have stood
        for (step in order.hulls.loose()) if (step is StructureStep.SpawnEntity) live.rememberHull(step.entity, step.at)
        val frozen = order.frozen
        return live.whileFrozen(frozen) {
            if (frozen.isNotEmpty()) {
                val _ = live.flushCapture()
            }
            work()
        }
    }
}
