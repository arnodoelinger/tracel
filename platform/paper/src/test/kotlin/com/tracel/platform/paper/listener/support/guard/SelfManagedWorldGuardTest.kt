package com.tracel.platform.paper.listener.support.guard

import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.support.Fixtures
import com.tracel.platform.paper.cartridges.common.AIR
import com.tracel.platform.paper.util.concurrent.GameClock
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SelfManagedWorldGuardTest {
    @Test
    fun `the flag covers only the call it wraps`() {
        val guard = SelfManagedWorldGuard()
        assertFalse(guard.isRestoring)
        guard.whileRestoring { assertTrue(guard.isRestoring) }
        assertFalse(guard.isRestoring, "and stops the moment the write returns — which water does not respect")
    }

    @Test
    fun `nesting restores the previous state rather than clearing it`() {
        val guard = SelfManagedWorldGuard()
        guard.whileRestoring {
            guard.whileRestoring { assertTrue(guard.isRestoring) }
            assertTrue(guard.isRestoring, "the outer restore is still running")
        }
        assertFalse(guard.isRestoring)
    }

    @Test
    fun `a read from before the restore wrote the cell is the restore's, not history`() {
        val guard = SelfManagedWorldGuard()
        val cell = BlockPos(Fixtures.world, 0, 64, 0)
        val now = GameClock.now()
        guard.wrote(listOf(StructureStep.SetBlock(cell, AIR, AIR)), tick = now)
        assertTrue(guard.wroteSince(cell, readTick = now - 1L))
    }

    @Test
    fun `water that moves in after the restore wrote the cell is history`() {
        val guard = SelfManagedWorldGuard()
        val cell = BlockPos(Fixtures.world, 0, 64, 0)
        val now = GameClock.now()
        guard.wrote(listOf(StructureStep.SetBlock(cell, AIR, AIR)), tick = now)
        assertFalse(guard.wroteSince(cell, readTick = now + 1L), "or the flow back into a restored room is never logged")
        assertFalse(guard.wroteSince(cell.copy(x = 1), readTick = now - 1L), "and a cell it never wrote is nobody's")
    }
}
