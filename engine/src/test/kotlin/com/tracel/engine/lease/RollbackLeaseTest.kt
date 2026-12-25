package com.tracel.engine.lease

import com.tracel.engine.model.rollback.LeaseAcquisition
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.engine.support.LedgerHarness
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RollbackLeaseTest {
    private val world = LedgerHarness()
    private val chest = block(0, 64, 0)
    private val steve = player(1)
    private val job = RollbackJobId(1)
    private val rival = RollbackJobId(2)

    private suspend fun planned() = world.mint(chest, diamond, 10).let { root ->
        world.move(chest, steve, diamond, 10)
        world.planner().plan(listOf(root.id))
    }

    @Test
    fun `a completed job releases its lease`() = runTest {
        val plan = planned()

        world.apply(job, plan, RollbackTarget.Uniform(chest))

        assertInstanceOf(LeaseAcquisition.Granted::class.java, world.leases.acquire(rival, plan.touchedLots))
    }

    @Test
    fun `a job that fails gives its lease back`() = runTest {
        val plan = planned()
        world.burn(steve, diamond, 10)

        val failure = runCatching {
            world.apply(job, plan, RollbackTarget.Uniform(chest))
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException, "the step should have failed, got $failure")
        assertInstanceOf(
            LeaseAcquisition.Granted::class.java,
            world.leases.acquire(rival, plan.touchedLots),
            "a failed job is over, its lots must not stay locked to it",
        )
    }
}
