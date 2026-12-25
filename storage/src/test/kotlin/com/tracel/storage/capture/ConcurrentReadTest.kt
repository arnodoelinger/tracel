package com.tracel.storage.capture

import com.tracel.engine.capture.Deed
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.storage.support.Stack
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ConcurrentReadTest {
    @Test
    fun `many readers and a writer do not get in each other's way`(@TempDir dir: Path) = runTest {
        withContext(Dispatchers.Default) {
            Stack(dir).use { stack ->
                val chest = block(0, 64, 0)
                val steve = player(1)

                val lot = stack.mint(chest, diamond, 512)

                coroutineScope {
                    val readers = (1..8).map {
                        async {
                            repeat(200) {
                                assertEquals(diamond, stack.repo.lot(lot.id).itemKey)
                                stack.repo.currentHolderOf(lot.id)
                                stack.log.query(LookupFilter(limit = 16))
                            }
                        }
                    }

                    val writer = async {
                        repeat(200) { i ->
                            stack.capture.record(Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_000L + i), listOf(
                                    HolderDelta(chest, diamond, -1),
                                    HolderDelta(steve, diamond, 1),
                                ))
                        }
                    }

                    (readers + writer).awaitAll()
                }

                assertEquals(200L, stack.ledger.totalOf(steve, diamond))
            }
        }
    }
}
