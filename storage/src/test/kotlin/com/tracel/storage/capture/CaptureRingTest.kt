package com.tracel.storage.capture

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.storage.TracelStorage
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.management.ManagementFactory
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class CaptureRingTest {
    private val chest = block(0, 64, 0)
    private val steve = player(1)

    private suspend fun warm(stack: Stack) {
        stack.mint(chest, diamond, 10_000_000)
        stack.gate.move(Deed(CauseKind.MACHINE, millis = 1L), diamond, 1, chest, steve)
        stack.drain()
    }

    @Test
    fun `an event survives the ring intact`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            warm(stack)
            val before = stack.ledger.totalOf(steve, diamond)

            assertTrue(stack.gate.move(Deed(CauseKind.MACHINE, millis = 5L), diamond, 7, chest, steve))
            assertEquals(1, stack.drain())
            assertEquals(before + 7, stack.ledger.totalOf(steve, diamond))
        }
    }

    @Test
    fun `a release resolves what the holder actually had, on the storage thread`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            warm(stack)
            stack.gate.move(Deed(CauseKind.MACHINE, millis = 5L), diamond, 20, chest, steve)
            stack.drain()

            assertTrue(stack.gate.empty(Deed(CauseKind.NATURAL, millis = 6L), steve, chest))
            assertEquals(1, stack.drain())
            assertEquals(0L, stack.ledger.totalOf(steve, diamond), "everything Steve held moved back")
        }
    }

    @Test
    fun `a full ring drops rather than waits, and counts what it dropped`(@TempDir dir: Path) = runTest {
        TracelStorage.open(dir, ringSlots = 16, overflowSlots = 0).use { storage ->
            val gate = CaptureGate(storage.ring)
            var accepted = 0
            repeat(100) { if (gate.move(
                deed = Deed(CauseKind.MACHINE, millis = it.toLong()),
                item = diamond,
                count = 1,
                from = chest,
                to = steve,
            )) accepted++ }

            assertEquals(5, accepted, "16 slots hold five three-slot events")
            assertEquals(95L, gate.dropped, "every refusal is counted, none of them waited")
        }
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    @Test
    fun `the ring drains in order under many concurrent producers`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            warm(stack)

            val producers = 8
            val each = 500
            val start = CountDownLatch(1)
            val done = CountDownLatch(producers)
            val threads = (0 until producers).map { p ->
                Thread {
                    start.await()
                    repeat(each) { i ->
                        stack.gate.move(
                            deed = Deed(CauseKind.MACHINE, millis = (p * each + i).toLong()),
                            item = diamond,
                            count = 1,
                            from = chest,
                            to = steve,
                        )
                    }
                    done.countDown()
                }.apply { isDaemon = true; startupName(p); start() }
            }
            start.countDown()
            assertTrue(done.await(30, TimeUnit.SECONDS), "producers must never block on a ring")
            threads.forEach { it.join(1000) }

            var drained = 0
            repeat(200) {
                drained += stack.drain()
                if (drained >= producers * each) return@repeat
            }
            assertEquals(producers * each, drained, "every published event must be drained exactly once")
            assertEquals(0L, stack.gate.dropped)
        }
    }

    @Suppress("BlockingMethodInNonBlockingContext")
    @Test
    fun `a steady-state enqueue allocates nothing on the calling thread`(@TempDir dir: Path) = runTest {
        val threads = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean
        Assumptions.assumeTrue(
            threads != null && threads.isThreadAllocatedMemorySupported,
            "this JVM cannot measure per-thread allocation",
        )
        requireNotNull(threads)
        threads.isThreadAllocatedMemoryEnabled = true

        Stack(dir).use { stack ->
            warm(stack)

            var allocated = -1L
            val worker = Thread {
                val id = Thread.currentThread().threadId()
                val deed = Deed(CauseKind.MACHINE, millis = 1L)
                repeat(2_000) { stack.gate.move(deed, diamond, 1, chest, steve) }
                val before = threads.getThreadAllocatedBytes(id)
                repeat(10_000) { stack.gate.move(deed, diamond, 1, chest, steve) }
                allocated = threads.getThreadAllocatedBytes(id) - before
            }
            worker.start()
            worker.join()

            assertTrue(
                allocated < 10_000,
                "10 000 enqueues allocated $allocated bytes on the producer thread — the point of the ring is that this is zero",
            )
        }
    }

    private fun Thread.startupName(index: Int) {
        name = "capture-producer-$index"
    }
}
