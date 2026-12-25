package com.tracel.storage.capture

import com.tracel.engine.capture.Deed
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.diamondBlock
import com.tracel.engine.support.Fixtures.player
import com.tracel.storage.support.Stack
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration.Companion.milliseconds

class DrainerTest {
    private val chest = block(0, 64, 0)
    private val steve = player(1)

    private suspend fun seed(stack: Stack, quantity: Long) {
        stack.ledger.mint(chest, diamond, Quantity(quantity), stack.counters.nextTxnId())
    }

    @Test
    fun `a whole batch of events becomes one unit of work`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            seed(stack, 500)
            repeat(400) { stack.gate.move(Deed(CauseKind.MACHINE, millis = 1000L + it), diamond, 1, chest, steve) }

            val before = stack.storage.engine.stats().writes
            assertEquals(400, stack.drain())
            val commits = stack.storage.engine.stats().writes - before

            assertEquals(400L, stack.ledger.totalOf(steve, diamond))
            assertTrue(commits <= 4, "400 events must not cost 400 commits, took $commits")
        }
    }

    @Test
    fun `one impossible event does not take the rest of its batch with it`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            seed(stack, 10)

            stack.gate.move(Deed(CauseKind.MACHINE, millis = 1L), diamond, 3, chest, steve)
            stack.gate.move(Deed(CauseKind.MACHINE, millis = 2L), diamondBlock, 99, chest, steve)
            stack.gate.move(Deed(CauseKind.MACHINE, millis = 3L), diamond, 4, chest, steve)

            stack.drain()

            assertEquals(7L, stack.ledger.totalOf(steve, diamond), "both possible moves must have landed")
            assertEquals(0L, stack.ledger.totalOf(steve, diamondBlock), "the impossible one must have landed nowhere")
            assertEquals(1L, stack.drainer.refused)
            assertEquals(2L, stack.drainer.events)
        }
    }

    @Test
    fun `the drain loop stops when its scope is cancelled`(@TempDir dir: Path) = runTest {
        withContext(Dispatchers.Default) {
            Stack(dir).use { stack ->
                seed(stack, 100)
                val scope = CoroutineScope(SupervisorJob() + EmptyCoroutineContext)
                val job: Job = stack.drainer.start(scope)

                repeat(50) { stack.gate.move(Deed(CauseKind.MACHINE, millis = 1L), diamond, 1, chest, steve) }
                withTimeout(10_000.milliseconds) {
                    while (stack.drainer.events < 50L) delay(5.milliseconds)
                }

                job.cancel()
                withTimeout(10_000.milliseconds) { job.join() }
                assertTrue(job.isCancelled, "cancellation has to actually work")

                val settled = stack.drainer.events
                stack.gate.move(Deed(CauseKind.MACHINE, millis = 1L), diamond, 1, chest, steve)
                delay(100.milliseconds)
                assertEquals(settled, stack.drainer.events)
                scope.cancel()
            }
        }
    }

    @Test
    fun `readers see a consistent view while the drainer is writing`(@TempDir dir: Path) = runTest {
        withContext(Dispatchers.Default) {
            Stack(dir).use { stack ->
                seed(stack, 5_000)
                val scope = CoroutineScope(SupervisorJob() + EmptyCoroutineContext)
                stack.drainer.start(scope)

                try {
                    coroutineScope {
                        val writer = async {
                            repeat(3_000) {
                                stack.gate.move(
                                    deed = Deed(CauseKind.MACHINE, millis = System.currentTimeMillis()),
                                    item = diamond,
                                    count = 1,
                                    from = chest,
                                    to = steve,
                                )
                                if (it % 200 == 0) delay(1.milliseconds)
                            }
                        }
                        val readers = (1..4).map {
                            async {
                                var reads = 0
                                while (reads < 100) {
                                    val total = stack.storage.atomically {
                                        stack.ledger.totalOf(steve, diamond) +
                                                stack.ledger.totalOf(chest, diamond)
                                    }
                                    assertEquals(5_000L, total, "a reader saw a torn intermediate state")
                                    reads++
                                    delay(1.milliseconds)
                                }
                                reads
                            }
                        }
                        (listOf(writer) + readers).awaitAll()
                    }
                } finally {
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `a captured event reaches the log as a queryable transaction`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            seed(stack, 100)
            stack.gate.move(Deed(CauseKind.MACHINE, steve, millis = 1_700_000_000_000L), diamond, 5, chest, steve)
            stack.drain()

            val found = stack.log.query(LookupFilter(holders = setOf(steve)))
            (val epochMillis, val causedBy, val flows) = found.first { it.cause == CauseKind.MACHINE }
            assertEquals(1_700_000_000_000L, epochMillis)
            assertEquals(steve, causedBy)
            assertEquals(5L, flows.single().quantity.raw)
            assertEquals(chest, flows.single().source)
            assertEquals(steve, flows.single().destination)
        }
    }

    @Test
    fun `an idle drain loop writes nothing at all`(@TempDir dir: Path) = runTest {
        withContext(Dispatchers.Default) {
            Stack(dir).use { stack ->
                seed(stack, 10)
                stack.drain()
                stack.storage.engine.sync()

                val scope = CoroutineScope(SupervisorJob() + EmptyCoroutineContext)
                val job = stack.drainer.start(scope)
                (val syncs, val writes) = stack.storage.engine.stats()
                val walBefore = walBytes(dir)

                delay(1_000.milliseconds)

                (val syncs1 = syncs, val writes1 = writes) = stack.storage.engine.stats()
                assertEquals(
                    syncs, syncs1,
                    "a quiet server forced the disk ${syncs1 - syncs} times in one idle second",
                )
                job.cancel()
                withTimeout(10_000.milliseconds) { job.join() }
                scope.cancel()

                assertEquals(
                    writes, writes1,
                    "a quiet server must not commit anything: ${writes1 - writes} commits in a second of nothing",
                )
                assertEquals(walBefore, walBytes(dir), "the log grew while nothing happened")
            }
        }
    }

    @Test
    fun `events trickling in one at a time cost one commit each, not more`(@TempDir dir: Path) = runTest {
        withContext(Dispatchers.Default) {
            Stack(dir).use { stack ->
                seed(stack, 100)
                stack.drain()

                val scope = CoroutineScope(SupervisorJob() + EmptyCoroutineContext)
                val job = stack.drainer.start(scope)
                val before = stack.storage.engine.stats().writes
                val syncsBefore = stack.storage.engine.stats().syncs

                val trickled = 20
                repeat(trickled) {
                    stack.gate.move(Deed(CauseKind.MACHINE, millis = 1L), diamond, 1, chest, steve)
                    delay(20.milliseconds)
                }
                withTimeout(10_000.milliseconds) {
                    while (stack.drainer.events < trickled.toLong()) delay(5.milliseconds)
                }

                val commits = stack.storage.engine.stats().writes - before
                val syncs = stack.storage.engine.stats().syncs - syncsBefore
                job.cancel()
                withTimeout(10_000.milliseconds) { job.join() }
                scope.cancel()

                assertTrue(
                    commits <= trickled.toLong() * 2,
                    "$trickled trickled events cost $commits commits — the loop is committing its own idleness",
                )
                assertTrue(syncs > 0, "the sync counter is not wired up — it never moved")
                assertTrue(
                    syncs <= trickled.toLong() * 2,
                    "$trickled trickled events forced the disk $syncs times",
                )
            }
        }
    }

    private fun walBytes(dir: Path): Long =
        Files.list(dir).use { stream ->
            stream.filter { it.toString().endsWith(".tracel-log") }
                .mapToLong { Files.size(it) }
                .sum()
        }
}
