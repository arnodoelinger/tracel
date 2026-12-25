package com.tracel.engine.rollback.job

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackOutcome
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.rollback.journal.memory.InMemoryLedgerJournal
import com.tracel.engine.support.CrashingRepository
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.engine.support.LedgerHarness
import com.tracel.engine.support.SimulatedCrash
import com.tracel.engine.support.run
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CrashSafetyTest {
    private data class Scenario(val world: LedgerHarness, val chest: HolderId.Block, val root: LotId)

    private suspend fun scenario(): Scenario {
        val world = LedgerHarness()
        val chest = block(0, 64, 0)
        val steve = player(1)
        val root = world.mint(chest, diamond, 10)
        world.move(chest, steve, diamond, 10)
        world.burn(steve, diamond, 4)
        return Scenario(world, chest, root.id)
    }

    @Test
    fun `a crash before any write leaves the ledger as it was, and the next run does it all`() = runTest {
        var crashAt = 0
        while (true) {
            val (world, chest, root) = scenario()
            val target = RollbackTarget.Uniform(chest)
            val journal = InMemoryLedgerJournal()
            val job = world.nextJob()
            val dying = LotLedger(CrashingRepository(world.repo, crashAt))

            val crash = runCatching { world.rollbackLedger(journal, dying).run(job, listOf(root), target) }
                .exceptionOrNull() ?: break
            assertTrue(crash is SimulatedCrash, "crash before write $crashAt should have fired, got $crash")
            assertEquals(0L, world.count(chest, diamond), "crash before write $crashAt: nothing was half-done")

            val outcome = world.rollbackLedger(journal).run(job, listOf(root), target)

            assertTrue(outcome is RollbackOutcome.Applied, "crash before write $crashAt: got $outcome")
            assertEquals(10L, world.count(chest, diamond), "crash before write $crashAt")
            assertEquals(10L, world.census(diamond), "crash before write $crashAt: no duplication, no loss")
            crashAt++
        }
        assertTrue(crashAt > 0, "no write was ever interrupted")
    }
}
