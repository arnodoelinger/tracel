package com.tracel.storage.world

import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.itemEntity
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GroundPositionsTest {
    @Test
    fun `a position round-trips`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val positions = StoredGroundPositions(stack.storage)
            val pile = itemEntity(1)

            positions.putAll(mapOf(pile to block(12, 64, -30)))

            assertEquals(block(12, 64, -30), positions.get(pile))
        }
    }

    @Test
    fun `a pile nothing ever saw answers null rather than guessing`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            assertNull(StoredGroundPositions(stack.storage).get(itemEntity(99)))
        }
    }

    @Test
    fun `a batch keeps each pile's own place, not the first one's`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val positions = StoredGroundPositions(stack.storage)
            val batch = (1L..20L).associate { itemEntity(it) to block(it.toInt(), 64, 0) }

            positions.putAll(batch)

            for ([pile, at] in batch) assertEquals(at, positions.get(pile), "$pile")
        }
    }

    @Test
    fun `remembering the same pile again moves it`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val positions = StoredGroundPositions(stack.storage)
            val pile = itemEntity(2)

            positions.putAll(mapOf(pile to block(0, 64, 0)))
            positions.putAll(mapOf(pile to block(0, 64, 9)))

            assertEquals(block(0, 64, 9), positions.get(pile), "a pile that drifted before it died")
        }
    }

    @Test
    fun `positions survive the store being reopened`(@TempDir dir: Path) = runTest {
        val pile = itemEntity(3)
        Stack(dir).use { stack ->
            StoredGroundPositions(stack.storage).putAll(mapOf(pile to block(7, 70, 7)))
        }
        Stack(dir).use { stack ->
            assertEquals(
                block(7, 70, 7),
                StoredGroundPositions(stack.storage).get(pile),
                "the whole reason this is on disk and not in a map",
            )
        }
    }

    @Test
    fun `an empty batch writes nothing and does not fail`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            StoredGroundPositions(stack.storage).putAll(emptyMap())
        }
    }
}
