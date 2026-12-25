package com.tracel.storage.ledger

import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.ledger.repository.memory.InMemoryLotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.LotMove
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.rollback.ledger.plan.LotPlanner
import com.tracel.engine.support.Fixtures.block
import com.tracel.engine.support.Fixtures.diamond
import com.tracel.engine.support.Fixtures.player
import com.tracel.storage.support.Stack
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Path
import kotlin.random.Random

class LedgerEquivalenceTest {
    private val holders: List<HolderId> = listOf(
        block(0, 64, 0), block(1, 64, 0), block(2, 64, 0), player(1), player(2), player(3),
    )
    private val items = listOf(ItemKey("minecraft:diamond"), ItemKey("minecraft:stick"), ItemKey("minecraft:coal"))
    private val plank = ItemKey("minecraft:oak_planks")

    private class Side(val repo: LotRepository) {
        val ledger = LotLedger(repo)
        var txn = 1L
        fun next() = TxnId(txn++)
    }

    @ParameterizedTest
    @ValueSource(longs = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16])
    fun `the store and the reference never disagree`(seed: Long, @TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val reference = Side(InMemoryLotRepository())
            val store = Side(stack.repo)
            val random = Random(seed)
            val made = ArrayList<LotId>()

            repeat(400) { step ->
                val op = random.nextInt(100)
                val a = holders.random(random)
                val b = (holders - a).random(random)
                val item = items.random(random)

                suspend fun both(block: suspend (Side) -> Unit) {
                    block(reference)
                    block(store)
                }

                when {
                    op < 25 -> {
                        val q = Quantity(random.nextLong(1, 40))
                        var lot: LotId? = null
                        both { lot = it.ledger.mint(a, item, q, it.next()).id }
                        made += lot!!
                    }

                    op < 50 -> {
                        val have = reference.ledger.totalOf(a, item)
                        if (have > 0) {
                            val q = Quantity(random.nextLong(1, have + 1))
                            both { it.ledger.move(a, b, item, q, it.next()) }
                        }
                    }

                    op < 64 -> {
                        val have = reference.ledger.totalOf(a, item)
                        if (have > 0) {
                            val q = Quantity(random.nextLong(1, have + 1))
                            both { it.ledger.move(a, HolderId.Sink(SinkKind.HAZARD), item, q, it.next()) }
                        }
                    }

                    op < 80 -> {
                        val placed = made.filter { reference.repo.currentHolderOf(it) != null }
                        if (placed.isNotEmpty()) {
                            val lot = placed.random(random)
                            val from = reference.repo.currentHolderOf(lot)!!
                            val to = holders.random(random)
                            both { it.ledger.rehome(from, to, lot) }
                        }
                    }

                    op < 86 -> {
                        val placed = made.filter { reference.repo.currentHolderOf(it) != null }
                        if (placed.isNotEmpty()) {
                            val lot = placed.random(random)
                            val from = reference.repo.currentHolderOf(lot)!!
                            both { side ->
                                val portion = side.ledger.takeLot(from, lot)
                                side.ledger.placeAll(b, listOf(portion))
                            }
                        }
                    }

                    op < 90 -> both { it.repo.relocate(a, b) }

                    op < 95 -> {
                        val wide = random.nextBoolean()
                        val placed = (if (wide) holders else listOf(a)).flatMap { reference.repo.accountQueue(it, item) }
                        val keep = random.nextInt(1, 4)
                        val moves = placed.filter { random.nextInt(keep) == 0 }.map { (val holder, val lot, val remaining) ->
                            LotMove(lot.id, holder, if (wide) holders.random(random) else b, remaining)
                        }.toMutableList()
                        if (wide) moves.shuffle(random)
                        val good = moves.size
                        if (moves.isNotEmpty() && random.nextInt(4) == 0) {
                            val bad = moves.random(random)
                            moves += if (random.nextBoolean()) bad else bad.copy(quantity = Quantity(bad.quantity.raw + 1))
                            moves += bad
                        }
                        both { side -> assertEquals(good, side.ledger.rehomeWhole(moves)) }
                    }

                    op < 97 -> {
                        val n = random.nextInt(200, 700)
                        repeat(n) {
                            var lot: LotId? = null
                            both { lot = it.ledger.mint(a, item, Quantity(1), it.next()).id }
                            made += lot!!
                        }
                    }

                    else -> {
                        val have = reference.ledger.totalOf(a, item)
                        if (have > 0) {
                            val q = Quantity(random.nextLong(1, have + 1))
                            var lot: LotId? = null
                            both {
                                lot = it.ledger.craft(
                                    listOf(Ingredient(a, item, q)),
                                    Product(b, plank, Quantity(q.raw * 2)),
                                    it.next(),
                                ).output.id
                            }
                            made += lot!!
                        }
                    }
                }
                agree(reference, store, made, random, "seed $seed, step $step, op $op")
            }
        }
    }

    private suspend fun agree(reference: Side, store: Side, made: List<LotId>, random: Random, at: String) {
        for (holder in holders) {
            assertEquals(reference.repo.totalsAt(holder), store.repo.totalsAt(holder), "$at: totals at $holder")
            for (item in items + plank) {
                assertEquals(queue(reference, holder, item), queue(store, holder, item), "$at: queue $holder $item")
            }
        }
        for (item in items + plank) {
            assertEquals(reference.repo.census(item), store.repo.census(item), "$at: census $item")
        }
        val refHolders = reference.repo.currentHoldersOf(made)
        assertEquals(refHolders, store.repo.currentHoldersOf(made), "$at: holders")
        for (lot in if (made.size <= 64) made else List(64) { made.random(random) }) {
            val holder = refHolders[lot] ?: continue
            assertEquals(
                reference.repo.placementOf(holder, lot)?.remaining,
                store.repo.placementOf(holder, lot)?.remaining,
                "$at: placement of $lot",
            )
        }
    }

    private suspend fun queue(side: Side, holder: HolderId, item: ItemKey) =
        side.repo.accountQueue(holder, item).map { (val lot, val remaining) -> lot.id to remaining }

    @Test
    fun `two fresh stores running the same history plan identical rollbacks`(@TempDir dir: Path) = runTest {
        suspend fun plan(path: Path): RollbackPlan = Stack(path).use { stack ->
            val chest = block(0, 64, 0)
            val root = stack.mint(chest, diamond, 10)
            stack.move(chest, player(1), diamond, 6)
            stack.move(chest, player(2), diamond, 4)
            stack.move(player(1), player(2), diamond, 2)
            LotPlanner(stack.repo).plan(listOf(root.id))
        }

        assertEquals(plan(dir.resolve("first")), plan(dir.resolve("second")), "ids must be assigned identically")
    }
}
