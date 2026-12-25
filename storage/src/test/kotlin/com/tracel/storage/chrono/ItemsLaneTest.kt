package com.tracel.storage.chrono

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.support.Fixtures.player
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.*
import kotlin.random.Random

class ItemsLaneTest {
    private val overworld = WorldId(UUID(0L, 1L))
    private val nether = WorldId(UUID(0L, 2L))
    private val steve = player(1)
    private val alex = player(2)
    private val items = listOf("minecraft:diamond", "minecraft:cobblestone", "minecraft:oak_log").map { ItemKey(it) }
    private val millis0 = 1_700_000_000_000L

    @Suppress("SameParameterValue")
    private fun transactions(n: Int): List<Transaction> {
        val random = Random(3)
        var millis = millis0
        val chests = List(6) { HolderId.Block(if (it == 5) nether else overworld, it * 40, 64, it * 25 - 60) }
        return (1..n).map { i ->
            millis += random.nextLong(0, 3000)
            val from = if (random.nextBoolean()) steve else chests[random.nextInt(chests.size)]
            val to = if (random.nextBoolean()) alex else chests[random.nextInt(chests.size)]
            val flows = (0 until random.nextInt(1, 4)).map {
                Flow(
                    items[random.nextInt(items.size)],
                    Quantity(random.nextLong(1, 64)),
                    from,
                    to,
                    if (random.nextInt(5) == 0) FlowKind.MINT else FlowKind.MOVE
                )
            }
            val cause = if (random.nextInt(9) == 0) CauseKind.ROLLBACK else CauseKind.PLAYER_ACTION
            Transaction(
                TxnId(i.toLong()), Seq(i.toLong()), millis, cause, if (random.nextInt(6) == 0) null else from, flows,
                flows.indices.filter { random.nextBoolean() }
                    .map { FlowLot(it, LotId(random.nextLong(1, 500)), Quantity(random.nextLong(1, 64))) },
                at = if (random.nextInt(4) == 0) null else BlockPos(
                    overworld,
                    random.nextInt(-60, 60),
                    64,
                    random.nextInt(-60, 60)
                ),
            )
        }
    }

    private fun touches(t: Transaction): List<HolderId?> =
        listOf(t.causedBy) + t.flows.flatMap { (val source, val destination) -> listOf(source, destination) }

    private fun blocks(t: Transaction): List<BlockPos> =
        (listOfNotNull(t.at) + touches(t).filterIsInstance<HolderId.Block>()
            .map { BlockPos(it.world, it.x, it.y, it.z) })

    private fun admits(f: LookupFilter, t: Transaction): Boolean {
        if (t.cause.isBookkeeping || !f.admitsTime(t.epochMillis)) return false
        if (f.causes.isNotEmpty() && t.cause !in f.causes) return false
        if (f.holders.isNotEmpty() && touches(t).none { it in f.holders }) return false
        if (f.excludedHolders.isNotEmpty() && touches(t).any { it in f.excludedHolders }) return false
        if (f.itemKeys.isNotEmpty() && t.flows.none { it.itemKey in f.itemKeys }) return false
        if (f.world != null && blocks(t).none { it.world == f.world }) return false
        val region = f.region
        return region == null || blocks(t).any { region.contains(it) }
    }

    private suspend fun assertItems(stack: Stack, written: List<Transaction>, label: String) {
        val since = millis0 + (written.maxOf { it.epochMillis } - millis0) / 2
        val all = Int.MAX_VALUE
        val filters = listOf(
            LookupFilter(limit = all),
            LookupFilter(limit = 40, offset = 9),
            LookupFilter(since = since, limit = all),
            LookupFilter(holders = setOf(steve), limit = all),
            LookupFilter(holders = setOf(alex), since = since, limit = all),
            LookupFilter(excludedHolders = setOf(steve), limit = all),
            LookupFilter(itemKeys = setOf(items[0]), limit = all),
            LookupFilter(causes = setOf(CauseKind.PLAYER_ACTION), limit = all),
            LookupFilter(world = nether, limit = all),
            LookupFilter(holders = setOf(HolderId.Block(overworld, 40, 64, -35)), limit = all),
            LookupFilter(holders = setOf(HolderId.Block(overworld, 80, 64, -10), steve), since = since, limit = all),
            LookupFilter(region = LookupRegion(overworld, -1, 2, -4, 1), limit = all),
            LookupFilter(
                region = LookupRegion(overworld, -4, 4, -4, 4),
                holders = setOf(steve),
                itemKeys = setOf(items[1]),
                limit = all
            ),
        )
        for ([i, f] in filters.withIndex()) {
            val want = written.asSequence().filter { admits(f, it) }.sortedByDescending { it.seq.raw }.drop(f.offset).take(f.limit)
                .map { t -> t.copy(flows = t.flows.filter { f.itemKeys.isEmpty() || it.itemKey in f.itemKeys }, lots = emptyList()) }
                .toList()
            val got = stack.log.query(f).map { it.copy(lots = emptyList()) }
            assertEquals(want, got, "$label: query $i, $f")
        }
        for (t in written.shuffled(Random(2)).take(60)) {
            assertEquals(t, stack.log.find(t.id), "$label: find ${t.id}")
            assertEquals(
                t.lots.sortedBy { it.flowIndex },
                stack.log.lotsAt(t.seq).sortedBy { it.flowIndex },
                "$label: lots of ${t.seq}"
            )
        }
        assertNull(stack.log.find(TxnId(999_999)))
        val together = stack.worldLog.queryTogether(
            stack.log,
            LookupFilter(since = since, limit = all),
            includeWorld = false
        ).second
        assertEquals(
            written.filter { admits(LookupFilter(since = since), it) }.sortedByDescending { it.seq.raw },
            together,
            "$label: with lots"
        )
    }

    @Test
    fun `items answer every filter the way a list would, merged or not, and after a reopen`(@TempDir dir: Path) =
        runTest {
            val written = transactions(900)
            Stack(dir).use { stack ->
                for (t in written.take(500)) stack.log.append(t)
                assertItems(stack, written.take(500), "fragments")
                Chrono.of(stack.storage).mergeAll()
                for (t in written.drop(500)) stack.log.append(t)
                assertItems(stack, written, "merged then more")
            }
            Stack(dir).use { assertItems(it, written, "reopened") }
        }

    @Test
    fun `a blast's drop is filed once per flow, and found whole from any tile it touched`(@TempDir dir: Path) =
        runTest {
            val flows = (0 until 140).map { i ->
                val tile = i % 100
                Flow(
                    items[i % items.size], Quantity(1),
                    HolderId.Block(overworld, (tile % 10) * 16 + 3, 60, (tile / 10) * 16 + 5),
                    HolderId.ItemEntity(UUID(7L, i.toLong())),
                    FlowKind.MOVE,
                )
            }
            val blast = Transaction(
                TxnId(1), Seq(1), millis0, CauseKind.EXPLOSION, steve, flows, emptyList(),
                at = BlockPos(overworld, 80, 60, 80),
            )
            Stack(dir).use { stack ->
                stack.log.append(blast)
                Chrono.of(stack.storage).mergeAll()
                val rows = stack.storage.read {
                    var n = 0
                    StoredCapsules(this).recent(Lane.ITEMS) { _, view -> n += view.rowCount; true }
                    n
                }
                assertEquals(140 + 139, rows)
                val far = LookupFilter(region = LookupRegion(overworld, 0, 0, 0, 0), limit = Int.MAX_VALUE)
                assertEquals(listOf(blast.copy(lots = emptyList())), stack.log.query(far).map { it.copy(lots = emptyList()) })
                val chest = LookupFilter(holders = setOf(flows[99].source), limit = Int.MAX_VALUE)
                assertEquals(140, stack.log.query(chest).single().flows.size)
                assertEquals(blast, stack.log.find(blast.id))
            }
        }

    @Test
    fun `a container's layout is the newest recording at or before the moment`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val chest = HolderId.Block(overworld, 3, 64, 3)
            val barrel = HolderId.Block(nether, 1, 64, 1)
            stack.containerSlots.record(chest, 100, mapOf(0 to (items[0] to 5L)))
            stack.containerSlots.record(
                chest,
                200,
                mapOf(0 to (items[0] to 5L), 4 to (items[2] to 64L))
            )
            stack.containerSlots.record(barrel, 150, mapOf(2 to (items[1] to 9L)))
            stack.containerSlots.record(chest, 300, emptyMap())
            Chrono.of(stack.storage).mergeAll()
            assertNull(stack.containerSlots.layoutAt(chest, 50))
            assertEquals(mapOf(0 to (items[0] to 5L)), stack.containerSlots.layoutAt(chest, 150))
            assertEquals(2, stack.containerSlots.layoutAt(chest, 250)?.size)
            assertEquals(emptyMap<Int, Pair<ItemKey, Long>>(), stack.containerSlots.layoutAt(chest, 999))
            assertEquals(mapOf(2 to (items[1] to 9L)), stack.containerSlots.layoutAt(barrel, 999))
            assertNull(stack.containerSlots.layoutAt(chest, 999, limit = 0))
        }
    }
}
