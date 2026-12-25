package com.tracel.engine.rollback.involution

import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.rollback.RemakeInput
import com.tracel.engine.model.rollback.RemakeOutput
import com.tracel.engine.model.rollback.UndoStep
import com.tracel.engine.rollback.material.deltas.physicalDeltasForUndo
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.diamondBlock
import com.tracel.engine.support.Fixtures.itemEntity
import com.tracel.engine.support.Fixtures.player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PhysicalDeltasForUndoTest {
    @Test
    fun `a Retract of a stack a Return already emptied is not a second take`() {
        val chest = block(0, 64, 0)
        val drop = itemEntity(3)
        val steps = listOf(
            UndoStep.Return(diamond, Quantity(64), from = chest, to = drop, lotId = LotId(1)),
            UndoStep.Retract(diamond, Quantity(64), from = chest, originalLot = LotId(2)),
        )
        assertEquals(
            mapOf(chest to mapOf(diamond to -64L), drop to mapOf(diamond to 64L)),
            physicalDeltasForUndo(steps),
        )
    }

    @Test
    fun `a Remake step debits every ingredient and credits the product, all at the same holder`() {
        val steve = player(1)

        val steps = listOf(
            UndoStep.Remake(
                outputs = listOf(RemakeOutput(LotId(2), Quantity(1), steve)),
                product = Product(steve, diamondBlock, Quantity(1)),
                inputs = listOf(RemakeInput(LotId(1), diamond, Quantity(9))),
            )
        )

        assertEquals(mapOf(steve to mapOf(diamond to -9L, diamondBlock to 1L)), physicalDeltasForUndo(steps))
    }
}
