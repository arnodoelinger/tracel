package com.tracel.storage.history

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.diamondBlock
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ContainerSlotLogTest {
    @Test
    fun `a layout round-trips every field`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val holder = block(1, 70, 1)
            val slots = mapOf(0 to (diamond to 64L), 13 to (diamondBlock to 3L))
            stack.containerSlots.record(holder, epochMillis = 1_000, slots)

            assertEquals(slots, stack.containerSlots.layoutAt(holder, asOfMillis = 1_000))
        }
    }

    @Test
    fun `layoutAt picks the newest entry at or before the instant asked`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val holder = block(2, 70, 2)
            val sorted = mapOf(0 to (diamond to 1L))
            val rearranged = mapOf(5 to (diamond to 1L))
            stack.containerSlots.record(holder, epochMillis = 1_000, sorted)
            stack.containerSlots.record(holder, epochMillis = 2_000, rearranged)

            assertEquals(sorted, stack.containerSlots.layoutAt(holder, asOfMillis = 1_500), "before the rearrange")
            assertEquals(rearranged, stack.containerSlots.layoutAt(holder, asOfMillis = 2_000), "at the rearrange")
            assertEquals(rearranged, stack.containerSlots.layoutAt(holder, asOfMillis = 9_999), "well after it")
        }
    }

    @Test
    fun `nothing old enough, or nothing at all, answers null`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val holder = block(3, 70, 3)
            assertNull(stack.containerSlots.layoutAt(holder, asOfMillis = 1_000), "no history at all")

            stack.containerSlots.record(holder, epochMillis = 5_000, mapOf(0 to (diamond to 1L)))
            assertNull(stack.containerSlots.layoutAt(holder, asOfMillis = 1_000), "only newer history exists")
        }
    }

    @Test
    fun `a container that emptied out still answers with an empty layout, not the one before it`(@TempDir dir: Path) =
        runTest {
            Stack(dir).use { stack ->
                val holder = block(4, 70, 4)
                stack.containerSlots.record(holder, epochMillis = 1_000, mapOf(0 to (diamond to 1L)))
                stack.containerSlots.record(holder, epochMillis = 2_000, emptyMap())

                assertEquals(emptyMap<Int, Pair<ItemKey, Long>>(), stack.containerSlots.layoutAt(holder, asOfMillis = 2_000))
            }
        }

    @Test
    fun `a different container's history never answers for this one`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val holder = block(5, 70, 5)
            val other = block(6, 70, 5)
            stack.containerSlots.record(other, epochMillis = 1_000, mapOf(0 to (diamond to 1L)))

            assertNull(stack.containerSlots.layoutAt(holder, asOfMillis = 1_000))
        }
    }
}
