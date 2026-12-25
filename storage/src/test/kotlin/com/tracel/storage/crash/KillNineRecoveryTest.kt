package com.tracel.storage.crash

import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.support.Fixtures
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.storage.support.Stack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.TimeUnit

class KillNineRecoveryTest {
    @Suppress("BlockingMethodInNonBlockingContext")
    @Test
    fun `every acknowledged commit survives a SIGKILL, and the store reopens clean`(@TempDir dir: Path) = runTest {
        val ledgerDir = dir.resolve("ledger")
        val process = withContext(Dispatchers.IO) {
            ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                "--enable-native-access=ALL-UNNAMED",
                CrashHarness::class.java.name,
                ledgerDir.toString(),
            )
                .redirectError(dir.resolve("harness.err").toFile())
                .start()
        }

        var acknowledged = 0L
        try {
            process.inputStream.bufferedReader().use { reader ->
                val deadline = System.currentTimeMillis() + 60_000
                while (System.currentTimeMillis() < deadline) {
                    val line = reader.readLine() ?: break
                    if (!line.startsWith(CrashHarness.COMMITTED)) continue
                    acknowledged = line.removePrefix(CrashHarness.COMMITTED).trim().toLong()
                    if (acknowledged >= 4_000) break
                }
            }
            assertTrue(acknowledged >= 4_000, "the harness only got to $acknowledged commits before dying on its own")
        } finally {
            process.destroyForcibly()
            process.waitFor(30, TimeUnit.SECONDS)
        }

        assertTrue(process.exitValue() != 0, "the process was supposed to be killed, not to finish")

        Stack(ledgerDir).use { stack ->
            val survived = stack.ledger.totalOf(player(1), diamond)
            assertTrue(
                survived >= acknowledged,
                "the process acknowledged $acknowledged durable moves but only $survived survived — " +
                        "that is data loss after an fsync returned",
            )
            assertEquals(
                100_000L,
                stack.ledger.census(diamond),
                "no unit may be created or lost by a crash: the census must still be exactly what was minted",
            )

            val before = stack.ledger.totalOf(player(1), diamond)
            stack.gate.move(
                deed = Deed(CauseKind.MACHINE, millis = System.currentTimeMillis()),
                item = diamond,
                count = 1,
                from = Fixtures.block(0, 64, 0),
                to = player(1),
            )
            stack.drain()
            assertEquals(
                before + 1,
                stack.ledger.totalOf(player(1), diamond),
                "the recovered store must still accept writes"
            )
        }
    }
}
