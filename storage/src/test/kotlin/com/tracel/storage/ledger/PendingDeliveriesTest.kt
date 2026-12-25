package com.tracel.storage.ledger

import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.diamondBlock
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.*

class PendingDeliveriesTest {
    @Test
    fun `pending deliveries are claimed exactly once`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val steve = UUID(0, 1)
            stack.pending.enqueueAll(steve, mapOf(diamond to 5L, diamondBlock to -1L), RollbackJobId(1), 1000)

            val claimed = stack.pending.claimFor(steve)
            assertEquals(mapOf(diamond to 5L, diamondBlock to -1L), claimed.associate { (val itemKey, val delta) -> itemKey to delta })
            assertEquals(emptyList<Any>(), stack.pending.claimFor(steve), "a claim empties the queue")
        }
    }

    @Test
    fun `one player's deliveries are not another's`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            stack.pending.enqueueAll(UUID(0, 1), mapOf(diamond to 5L), RollbackJobId(1), 1000)
            stack.pending.enqueueAll(UUID(0, 2), mapOf(diamond to 9L), RollbackJobId(1), 1000)
            assertEquals(listOf(5L), stack.pending.claimFor(UUID(0, 1)).map { it.delta })
            assertEquals(listOf(9L), stack.pending.claimFor(UUID(0, 2)).map { it.delta })
        }
    }
}
