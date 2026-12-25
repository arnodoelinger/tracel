package com.tracel.storage.capture

import com.tracel.engine.capture.Deed
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockExtras
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.engine.support.TestShapes
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.*

class WorldCaptureTest {
    private val world = WorldId(UUID(0L, 1L))
    private val stone = BlockShape(BlockDataKey("minecraft:stone"))
    private val steve = player(1)

    @Suppress("SameParameterValue")
    private fun broke(x: Int, y: Int, z: Int) = BlockEdit(BlockPos(world, x, y, z), stone, TestShapes.AIR)

    @Test
    fun `a block edit crosses the ring and lands in the world log`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val at = BlockPos(world, 10, 70, -3)
            assertTrue(
                stack.gate.blocks(
                    deed = Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_700_000_000_000L),
                    action = ActionKind.BLOCK_BREAK,
                    world = world,
                    edits = listOf(BlockEdit(at, stone, TestShapes.AIR)),
                )
            )
            stack.drain()

            (val action, val cause, val causedBy, val epochMillis, val at1 = at) = stack.worldLog.at(at).single()
            assertEquals(ActionKind.BLOCK_BREAK, action)
            assertEquals(CauseKind.PLAYER_ACTION, cause)
            assertEquals(steve, causedBy)
            assertEquals(1_700_000_000_000L, epochMillis)
            assertEquals(at, at1)
        }
    }

    @Test
    fun `one explosion is one header and forty records, each at its own coordinate`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val edits = (0 until 40).map { broke(it, 70, 0) }
            assertTrue(
                stack.gate.blocks(Deed(CauseKind.EXPLOSION, millis = 1L), ActionKind.BLOCK_BREAK, world, edits)
            )
            stack.drain()

            assertEquals(40, stack.worldLog.query(LookupFilter(limit = 100)).size)
            assertEquals(1, stack.worldLog.at(BlockPos(world, 7, 70, 0)).size)
        }
    }

    @Test
    fun `a block that did not actually change is not written down`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            stack.gate.blocks(
                deed = Deed(CauseKind.NATURAL, millis = 1L),
                action = ActionKind.BLOCK_CHANGE,
                world = world,
                edits = listOf(BlockEdit(BlockPos(world, 1, 1, 1), stone, stone)),
            )
            stack.drain()

            assertTrue(stack.worldLog.query(LookupFilter()).isEmpty())
        }
    }

    @Test
    fun `an edit carrying extras is refused by the ring so the caller takes the slow path`(@TempDir dir: Path) =
        runTest {
            Stack(dir).use { stack ->
                val sign = BlockShape(BlockDataKey("minecraft:oak_sign"), BlockExtras.Opaque(byteArrayOf(1, 2, 3)))
                assertFalse(
                    stack.gate.blocks(
                        deed = Deed(CauseKind.PLAYER_ACTION, steve, millis = 1L),
                        action = ActionKind.BLOCK_BREAK,
                        world = world,
                        edits = listOf(BlockEdit(BlockPos(world, 0, 0, 0), sign, TestShapes.AIR)),
                    ),
                    "a variable-length shape does not fit a 24-byte slot and must say so",
                )
                stack.drain()
                assertTrue(stack.worldLog.query(LookupFilter()).isEmpty())
            }
        }

    @Test
    fun `a block edit and an item movement drain together and stay in their own logs`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val at = BlockPos(world, 4, 64, 4)
            stack.mint(block(4, 64, 4), diamond, 3)

            stack.gate.blocks(
                deed = Deed(CauseKind.BLOCK_BREAK, steve, millis = 10L),
                action = ActionKind.BLOCK_BREAK,
                world = world,
                edits = listOf(BlockEdit(at, BlockShape(BlockDataKey("minecraft:chest[facing=north]")), TestShapes.AIR)),
            )
            stack.gate.move(Deed(CauseKind.BLOCK_BREAK, steve, millis = 11L), diamond, 3, block(4, 64, 4), steve)
            stack.drain()

            assertEquals(1, stack.worldLog.at(at).size, "the shape change is in the world log")
            assertEquals(1, stack.log.query(LookupFilter(holders = setOf(steve))).size, "the material is in the other")
            assertEquals(3L, stack.ledger.totalOf(steve, diamond))
        }
    }
}
