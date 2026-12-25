package com.tracel.engine.ledger

import com.tracel.engine.model.item.Quantity
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.LedgerHarness
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class LotLedgerTest {
    private val world = LedgerHarness()
    private val chest = block(0, 64, 0)

    @Test
    fun `withdraw takes the oldest lot first`() = runTest {
        val older = world.mint(chest, diamond, 3)
        world.mint(chest, diamond, 5)

        val taken = world.ledger.takeFifo(chest, diamond, Quantity(3), world.nextTxn())

        assertEquals(listOf(older.id), taken.map { it.lotId })
        assertEquals(5L, world.count(chest, diamond))
    }

    @Test
    fun `a partial withdraw splits the oldest lot and leaves the remainder oldest`() = runTest {
        world.mint(chest, diamond, 10)
        world.mint(chest, diamond, 4)

        world.ledger.takeFifo(chest, diamond, Quantity(3), world.nextTxn())
        assertEquals(listOf(7L, 4L), world.repo.accountQueue(chest, diamond).map { it.remaining.raw })

        val second = world.ledger.takeFifo(chest, diamond, Quantity(7), world.nextTxn())
        assertEquals(7L, second.single().quantity.raw)
        assertEquals(4L, world.count(chest, diamond))
    }

    @Test
    fun `a failed withdrawal spanning several lots leaves every one of them placed`() = runTest {
        world.mint(chest, diamond, 3)
        world.mint(chest, diamond, 3)

        assertThrows<IllegalStateException> { world.ledger.takeFifo(chest, diamond, Quantity(7), world.nextTxn()) }

        assertEquals(mapOf(diamond to Quantity(6)), world.ledger.totalsAt(chest))
        assertEquals(2, world.repo.accountQueue(chest, diamond).size)
    }

    @Test
    fun `relocate keeps fifo order so the next withdrawal still takes the older lot`() = runTest {
        val to = block(0, 64, 1)
        val older = world.mint(chest, diamond, 1)
        world.mint(to, diamond, 1)

        world.repo.relocate(chest, to)

        assertEquals(older.id, world.ledger.takeFifo(to, diamond, Quantity(1), world.nextTxn()).single().lotId)
    }
}
