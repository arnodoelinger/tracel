package com.tracel.tests.capture

import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.log.memory.InMemoryTransactionLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.tests.support.Fixtures.block
import com.tracel.tests.support.Fixtures.diamond
import com.tracel.tests.support.Fixtures.itemEntity
import com.tracel.tests.support.Fixtures.player
import com.tracel.tests.support.LedgerHarness
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class RecorderTest {
    @Test
    fun `a matched move updates the ledger and logs one transaction`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val chest = block(0, 64, 0)
        val steve = player(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        world.ledger.mint(chest, diamond, Quantity(10), world.nextTxn())
        val deltas = listOf(HolderDelta(chest, diamond, -4L), HolderDelta(steve, diamond, 4L))

        val transaction =
            coordinator.record(Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_000L), deltas)

        checkNotNull(transaction)
        assertEquals(1, transaction.flows.size)
        assertEquals(FlowKind.MOVE, transaction.flows.single().kind)
        assertEquals(6L, world.ledger.totalOf(chest, diamond))
        assertEquals(4L, world.ledger.totalOf(steve, diamond))
        assertEquals(transaction, log.find(transaction.id))
    }

    @Test
    fun `an unmatched gain mints, and the mint is what gets logged`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val steve = player(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val transaction = coordinator.record(
            deed = Deed(CauseKind.UNKNOWN, millis = 1_000L),
            deltas = listOf(HolderDelta(steve, diamond, 3L)),
        )

        checkNotNull(transaction)
        assertEquals(FlowKind.MINT, transaction.flows.single().kind)
        assertEquals(3L, world.ledger.totalOf(steve, diamond))
    }

    @Test
    fun `craft consumes ingredients and produces the output as one transaction`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val steve = player(1)
        val stick = ItemKey("minecraft:stick")
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        world.ledger.mint(steve, diamond, Quantity(2), world.nextTxn())

        val transaction = requireNotNull(
            coordinator.craft(
                deed = Deed(CauseKind.CRAFT, steve, millis = 1_000L),
                ingredients = listOf(Ingredient(steve, diamond, Quantity(2))),
                product = Product(steve, stick, Quantity(4)),
            )
        )

        assertEquals(CauseKind.CRAFT, transaction.cause)
        assertEquals(0L, world.ledger.totalOf(steve, diamond))
        assertEquals(4L, world.ledger.totalOf(steve, stick))

        val transformIn = transaction.flows.single { it.kind == FlowKind.TRANSFORM_IN }
        assertEquals(diamond, transformIn.itemKey)
        assertEquals(steve, transformIn.source)
        assertEquals(HolderId.Sink(SinkKind.CRAFT_CONSUME), transformIn.destination)

        val transformOut = transaction.flows.single { it.kind == FlowKind.TRANSFORM_OUT }
        assertEquals(stick, transformOut.itemKey)
        assertEquals(HolderId.Source(SourceKind.CRAFT), transformOut.source)
        assertEquals(steve, transformOut.destination)

        assertEquals(transaction, log.find(transaction.id))
    }

    @Test
    fun `a craft carries the place it happened, or no radius query can ever find it`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val steve = player(1)
        val stick = ItemKey("minecraft:stick")
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }
        val bench = BlockPos(WorldId(java.util.UUID(0L, 7L)), 12, 64, -30)

        world.ledger.mint(steve, diamond, Quantity(2), world.nextTxn())

        val transaction = requireNotNull(
            coordinator.craft(
                deed = Deed(CauseKind.CRAFT, steve, at = bench, millis = 1_000L),
                ingredients = listOf(Ingredient(steve, diamond, Quantity(2))),
                product = Product(steve, stick, Quantity(4)),
            )
        )

        assertEquals(bench, transaction.at)
        assertEquals(bench, log.find(transaction.id)?.at)
    }

    @Test
    fun `book bypasses the balancer, using exactly the sink kind the caller chose`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val ground = itemEntity(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        world.ledger.mint(ground, diamond, Quantity(5), world.nextTxn())

        val flow = Flow(diamond, Quantity(5), ground, HolderId.Sink(SinkKind.DESPAWN), FlowKind.BURN)
        val transaction =
            coordinator.book(Deed(CauseKind.NATURAL, millis = 1_000L), listOf(flow))

        checkNotNull(transaction)
        assertEquals(CauseKind.NATURAL, transaction.cause)
        assertEquals(flow, transaction.flows.single())
        assertEquals(0L, world.ledger.totalOf(ground, diamond))
        assertEquals(transaction, log.find(transaction.id))
    }

    @Test
    fun `book with no flows records nothing`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val transaction =
            coordinator.book(Deed(CauseKind.NATURAL, millis = 1_000L), emptyList())

        assertNull(transaction)
    }

    @Test
    fun `an empty diff records nothing - no transaction, no log entry`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val transaction =
            coordinator.record(Deed(CauseKind.UNKNOWN, millis = 1_000L), emptyList())

        assertNull(transaction)
    }

    @Test
    fun `a capture that cannot fully apply applies none of it, and logs nothing`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val chest = block(0, 64, 0)
        val steve = player(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val stone = ItemKey("minecraft:stone")
        val deltas = listOf(HolderDelta(steve, stone, 3L), HolderDelta(chest, diamond, -5L))

        assertThrows<IllegalStateException> {
            coordinator.record(Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_000L), deltas)
        }

        assertEquals(0L, world.ledger.totalOf(steve, stone), "the satisfiable half must not have been applied on its own")
        assertEquals(0L, world.ledger.census(stone))
        assertTrue(log.all().isEmpty(), "nothing may be applied without a transaction recording it")
    }

    @Test
    fun `book refuses a flow set it cannot fully apply, leaving the ledger untouched`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val ground = itemEntity(7)
        val steve = player(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        world.ledger.mint(ground, diamond, Quantity(2), world.nextTxn())

        val flows = listOf(
            Flow(diamond, Quantity(2), ground, steve, FlowKind.MOVE),
            Flow(diamond, Quantity(1), ground, HolderId.Sink(SinkKind.DESPAWN), FlowKind.BURN),
        )

        assertThrows<IllegalStateException> {
            coordinator.book(Deed(CauseKind.NATURAL, millis = 1_000L), flows)
        }

        assertEquals(2L, world.ledger.totalOf(ground, diamond), "the ground item keeps everything it had")
        assertEquals(0L, world.ledger.totalOf(steve, diamond), "the first flow must not have landed on its own")
        assertTrue(log.all().isEmpty())
    }

    @Test
    fun `a flow drawing on what an earlier flow in the same capture deposited is allowed`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val chest = block(0, 64, 0)
        val steve = player(1)
        val ground = itemEntity(7)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        world.ledger.mint(chest, diamond, Quantity(5), world.nextTxn())

        val flows = listOf(
            Flow(diamond, Quantity(5), chest, steve, FlowKind.MOVE),
            Flow(diamond, Quantity(5), steve, ground, FlowKind.MOVE),
        )

        val transaction =
            coordinator.book(Deed(CauseKind.NATURAL, millis = 1_000L), flows)

        checkNotNull(transaction)
        assertEquals(5L, world.ledger.totalOf(ground, diamond))
        assertEquals(0L, world.ledger.totalOf(steve, diamond))
    }

    @Test
    fun `a move out of a holder the ledger never credited mints the shortfall rather than failing`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val steve = player(1)
        val ground = itemEntity(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val deltas = listOf(HolderDelta(steve, diamond, -2L), HolderDelta(ground, diamond, 2L))

        val transaction = coordinator.record(
            deed = Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_000L),
            deltas = deltas,
            mintable = { it is HolderId.Player },
        )

        checkNotNull(transaction)
        assertEquals(2L, world.ledger.totalOf(ground, diamond), "the diamonds end up on the floor")
        assertEquals(0L, world.ledger.totalOf(steve, diamond), "and none of them stay on Steve")
        val mint = transaction.flows.first()
        assertEquals(FlowKind.MINT, mint.kind, "the mint is logged, and logged before the move that needs it")
        assertEquals(SourceKind.UNATTRIBUTED, (mint.source as HolderId.Source).kind)
        assertEquals(FlowKind.MOVE, transaction.flows.last().kind)
    }

    @Test
    fun `a shortfall at a holder the policy excludes is refused, not minted`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val steve = player(1)
        val ground = itemEntity(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val deltas = listOf(HolderDelta(ground, diamond, -2L), HolderDelta(steve, diamond, 2L))

        assertThrows<IllegalStateException> {
            coordinator.record(Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_000L), deltas, { it is HolderId.Player })
        }
        assertEquals(0L, world.ledger.totalOf(steve, diamond), "nothing was handed over")
    }

    @Test
    fun `without the flag that same move is still refused outright`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val steve = player(1)
        val ground = itemEntity(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val deltas = listOf(HolderDelta(steve, diamond, -2L), HolderDelta(ground, diamond, 2L))

        assertThrows<IllegalStateException> {
            coordinator.record(Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_000L), deltas)
        }
    }

    @Test
    fun `a mint and a withdrawal of the same material in one transaction both apply`() = runTest {
        val world = LedgerHarness()
        val log = InMemoryTransactionLog()
        val bush = block(10, 64, 10)
        val steve = player(1)
        var nextSeqRaw = 1L
        val coordinator = Recorder(world.ledger, log, world::nextTxn) { Seq(nextSeqRaw++) }

        val flows = listOf(
            Flow(diamond, Quantity(3), HolderId.Source(SourceKind.WORLDGEN), bush, FlowKind.MINT),
            Flow(diamond, Quantity(3), bush, steve, FlowKind.MOVE),
        )

        val transaction =
            coordinator.book(Deed(CauseKind.PLAYER_ACTION, steve, millis = 1_000L), flows)

        assertEquals(3L, world.ledger.totalOf(steve, diamond), "the material ends up in the hand")
        assertEquals(0L, world.ledger.totalOf(bush, diamond), "and none of it is left behind in the plant")
        assertEquals(1, log.all().size, "one transaction, not a mint and a move filed separately")
        assertEquals(2, transaction?.flows?.size)
    }
}
