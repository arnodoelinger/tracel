package com.tracel.storage.crash

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.rollback.Reservation
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackOutcome
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.support.CrashingRepository
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.engine.support.SimulatedCrash
import com.tracel.engine.support.run
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class CrashRecoveryTest {
    @Test
    fun `a rollback crashed mid-flight resumes correctly after a real reopen`(@TempDir dir: Path) = runTest {
        val chest = block(0, 64, 0)
        val steve = player(1)

        val root = Stack(dir).use { stack ->
            val lot = stack.mint(chest, diamond, 10)
            stack.move(chest, steve, diamond, 10)
            stack.burn(steve, diamond, 4, SinkKind.HAZARD)
            lot.id
        }

        val job = RollbackJobId(1)
        val target = RollbackTarget.Uniform(chest)

        val crash = Stack(dir).use { stack ->
            val dying = LotLedger(CrashingRepository(stack.repo, crashAt = 1))
            runCatching { stack.rollbackLedger(dying).run(job, listOf(root), target) }.exceptionOrNull()
        }
        assertTrue(crash is SimulatedCrash, "the crash injection must actually have fired, got $crash")

        Stack(dir).use { stack ->
            assertEquals(0L, stack.ledger.totalOf(chest, diamond), "nothing was half-done")

            val outcome = stack.rollbackLedger().run(job, listOf(root), target)

            assertTrue(outcome is RollbackOutcome.Applied, "got $outcome")
            assertEquals(10L, stack.ledger.totalOf(chest, diamond))
            assertEquals(10L, stack.ledger.census(diamond), "no duplication, no loss, across a real restart")
        }
    }

    @Test
    fun `re-running a completed rollback changes nothing`(@TempDir dir: Path) = runTest {
        val chest = block(0, 64, 0)
        val steve = player(1)

        Stack(dir).use { stack ->
            val root = stack.mint(chest, diamond, 10)
            stack.move(chest, steve, diamond, 6)

            val job = RollbackJobId(1)
            val target = RollbackTarget.Uniform(chest)
            val coordinator = stack.rollbackLedger()
            val granted = coordinator.reserve(job, listOf(root.id), target) as Reservation.Granted
            val _ = coordinator.apply(granted, target)
            val afterFirst = stack.ledger.totalOf(chest, diamond)
            val censusAfterFirst = stack.ledger.census(diamond)

            val _ = coordinator.apply(granted, target)

            assertEquals(
                afterFirst,
                stack.ledger.totalOf(chest, diamond),
                "a rollback is idempotent or it is a dupe machine"
            )
            assertEquals(censusAfterFirst, stack.ledger.census(diamond))
        }
    }
}
