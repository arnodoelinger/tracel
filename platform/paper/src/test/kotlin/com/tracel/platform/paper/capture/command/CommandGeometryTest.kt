package com.tracel.platform.paper.capture.command

import org.bukkit.util.BlockVector
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CommandGeometryTest {
    @Test
    fun `a single-block box is just that one block`() {
        val box = fillBox(BlockVector(5, 64, 5), BlockVector(5, 64, 5), maxBlocks = DEFAULT_LIMIT)!!
        assertEquals(5 until 6, box.xBlocks())
        assertEquals(64 until 65, box.yBlocks())
        assertEquals(5 until 6, box.zBlocks())
        assertEquals(1.0, box.volume)
    }

    @Test
    fun `both corners are inclusive regardless of which one is smaller`() {
        val box = fillBox(BlockVector(2, 0, 0), BlockVector(0, 0, 0), maxBlocks = DEFAULT_LIMIT)!!
        assertEquals(0 until 3, box.xBlocks())
        assertEquals(0 until 1, box.yBlocks())
        assertEquals(0 until 1, box.zBlocks())
    }

    @Test
    fun `a box over the gamerule limit is refused rather than truncated`() {
        assertNull(fillBox(BlockVector(0, 0, 0), BlockVector(63, 63, 63), maxBlocks = DEFAULT_LIMIT))
    }

    @Test
    fun `a box past the vanilla default is captured when the gamerule allows it`() {
        assertNotNull(fillBox(BlockVector(0, 0, 0), BlockVector(63, 63, 63), maxBlocks = 262_144))
    }

    @Test
    fun `a lowered gamerule refuses a box the vanilla default would allow`() {
        assertNull(fillBox(BlockVector(0, 0, 0), BlockVector(9, 9, 9), maxBlocks = 100))
    }

    @Test
    fun `clone offsets the source volume to sit at the destination corner`() {
        val box = cloneDestBox(
            srcFrom = BlockVector(0, 0, 0),
            srcTo = BlockVector(1, 0, 0),
            dstOrigin = BlockVector(100, 5, -3),
            maxBlocks = DEFAULT_LIMIT,
        )!!
        assertEquals(100 until 102, box.xBlocks())
        assertEquals(5 until 6, box.yBlocks())
        assertEquals(-3 until -2, box.zBlocks())
    }

    @Test
    fun `clone destination volume is refused past the same limit as fill`() {
        assertNull(
            cloneDestBox(
                BlockVector(0, 0, 0),
                BlockVector(63, 63, 63),
                BlockVector(0, 0, 0),
                maxBlocks = DEFAULT_LIMIT,
            ),
        )
    }

    companion {
        private const val DEFAULT_LIMIT = 32_768
    }
}
