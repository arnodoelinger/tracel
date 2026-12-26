package com.tracel.platform.common.capture.material.flow

import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.support.Fixtures
import com.tracel.platform.common.capture.material.drop.BlockDrop
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.*

class DispenseFlowsTest {
    private val world = Fixtures.world
    private val dispenser = HolderId.Block(world, 10, 64, 10)
    private val diamond = ItemKey("minecraft:diamond")
    private val arrow = ItemKey("minecraft:arrow")

    @Test
    fun `a shot item-block is claimed by the ground item, so it moves and can be taken back`() {
        val ground = HolderId.ItemEntity(UUID(0L, 42L))
        val flows = flowsFor(
            dispenser,
            believed = mapOf(diamond to 1L),
            result = BlockDrop.ReleaseResult(
                unclaimed = emptyMap(),
                claimed = listOf(BlockDrop.ClaimedDrop(diamond, 1L, ground)),
            ),
        )

        (val source, val destination, val kind) = flows.single()
        assertEquals(FlowKind.MOVE, kind)
        assertEquals(dispenser, source)
        assertEquals(ground, destination)
        assertTrue(flows.none { it.kind == FlowKind.BURN }, "the diamond is on the floor, not destroyed")
    }

    @Test
    fun `a shot arrow claims nothing, so the stack is burned rather than moved`() {
        val flows = flowsFor(
            dispenser,
            believed = mapOf(arrow to 1L),
            result = BlockDrop.ReleaseResult(unclaimed = mapOf(arrow to 1L), claimed = emptyList()),
        )

        (val source, val destination, val kind) = flows.single()
        assertEquals(FlowKind.BURN, kind)
        assertEquals(dispenser, source)
        assertEquals(HolderId.Sink(SinkKind.UNATTRIBUTED), destination)
    }

    @Test
    fun `a dispenser nobody watched being filled mints what it gives up before moving it`() {
        val ground = HolderId.ItemEntity(UUID(0L, 43L))
        val flows = flowsFor(
            dispenser,
            believed = emptyMap(),
            result = BlockDrop.ReleaseResult(
                unclaimed = emptyMap(),
                claimed = listOf(BlockDrop.ClaimedDrop(diamond, 1L, ground)),
            ),
        )

        assertEquals(2, flows.size)
        (val source, val destination, val kind) = flows.first()
        assertEquals(FlowKind.MINT, kind, "the mint has to land before the move that spends it")
        assertEquals(HolderId.Source(SourceKind.WORLDGEN), source)
        assertEquals(dispenser, destination)
        assertEquals(FlowKind.MOVE, flows.last().kind)
    }
}
