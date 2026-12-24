package com.tracel.storage.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.LotContribution
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.UnmadeOutput
import com.tracel.engine.model.rollback.destinationFor
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockExtras
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityExtras
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.storage.codec.Tag
import com.tracel.storage.support.Stack
import com.tracel.tests.support.Fixtures.block
import com.tracel.tests.support.Fixtures.player
import com.tracel.tests.support.TestShapes
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.foreign.ValueLayout
import java.nio.file.Files
import java.nio.file.Path
import java.util.*

class RollbackJobPersistenceTest {
    private val world = WorldId(UUID(0L, 1L))
    private val at = BlockPos(world, 10, 70, -3)
    private val boat = UUID(9, 9)

    private val plan = RollbackPlan(
        listOf(
            RollbackStep.Take(LotId(1), Quantity(3), block(0, 64, 0)),
            RollbackStep.Mint(LotId(2), Quantity(1), SinkKind.HAZARD),
            RollbackStep.Unmake(
                listOf(UnmadeOutput(LotId(3), player(1))),
                listOf(LotContribution(LotId(4), Quantity(9))),
                TxnId(7),
                player(1)
            ),
            RollbackStep.Unmake(
                listOf(UnmadeOutput(LotId(5), player(1)), UnmadeOutput(LotId(6), player(1))),
                listOf(LotContribution(LotId(7), Quantity(2))),
                TxnId(8),
                player(1),
            ),
        )
    )

    private val create = listOf(
        StructureStep.SetBlock(
            at,
            BlockShape(BlockDataKey("minecraft:chest[facing=north]"), BlockExtras.Opaque(byteArrayOf(1, 2, 3))),
            TestShapes.AIR,
        ),
        StructureStep.SpawnEntity(
            at,
            boat,
            EntityShape(EntityTypeKey("minecraft:chest_boat"), 10.5, 70.25, -3.75, 90f, -12.5f),
        ),
        StructureStep.SpawnEntity(
            at,
            UUID(11, 11),
            EntityShape(EntityTypeKey("minecraft:mooshroom"), 1.5, 70.0, -3.5, 12f, 4f),
            EntityShape(
                EntityTypeKey("minecraft:mooshroom"), 1.75, 70.0, -3.25, 15f, 4f,
                EntityExtras.Leashed(UUID(12, 12), EntityExtras.Opaque(byteArrayOf(7, 7))),
            ),
        ),
    )

    private val destroy = listOf(
        StructureStep.SetBlock(
            BlockPos(world, 11, 70, -3),
            TestShapes.AIR,
            BlockShape(BlockDataKey("minecraft:cobblestone"))
        ),
    )

    @Test
    fun `a job with both halves round-trips whole`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val record = RollbackJobRecord(RollbackJobId(1), plan, RollbackTarget.Uniform(player(1)), create, destroy)
            stack.jobs.save(record)

            val read = stack.jobs.find(RollbackJobId(1))!!
            assertEquals(plan.steps, read.plan.steps)
            assertEquals(RollbackTarget.Uniform(player(1)), read.target)
            assertEquals(create, read.create)
            assertEquals(destroy, read.destroy)
        }
    }

    @Test
    fun `a job's target and run time round-trip`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val record = RollbackJobRecord(
                RollbackJobId(20), plan, RollbackTarget.Uniform(player(1)), create, destroy,
                targetTimeMillis = 12_345L, executedAtMillis = 67_890L,
            )
            stack.jobs.save(record)

            val read = stack.jobs.find(RollbackJobId(20))!!
            assertEquals(12_345L, read.targetTimeMillis)
            assertEquals(67_890L, read.executedAtMillis)
        }
    }

    @Test
    fun `a job with no lower time bound round-trips a null target time`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val record = RollbackJobRecord(
                RollbackJobId(21), plan, RollbackTarget.Uniform(player(1)),
                targetTimeMillis = null, executedAtMillis = 5_000L,
            )
            stack.jobs.save(record)

            val read = stack.jobs.find(RollbackJobId(21))!!
            assertNull(read.targetTimeMillis)
            assertEquals(5_000L, read.executedAtMillis)
        }
    }

    @Test
    fun `a job written before the timestamps existed reads back as unknown, not broken`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val id = RollbackJobId(22)
            stack.jobs.save(RollbackJobRecord(id, plan, RollbackTarget.Uniform(player(1)), create, destroy))

            val current = stack.storage.read { get(Tag.RB_JOB[id.raw])!! }
            val legacy = ByteArray(16) { i -> current.get(ValueLayout.JAVA_BYTE, i.toLong()) }
            stack.storage.write { put(Tag.RB_JOB[id.raw], legacy) }

            val read = stack.jobs.find(id)!!
            assertNull(read.targetTimeMillis)
            assertEquals(0L, read.executedAtMillis)
            assertEquals(create, read.create, "everything else still reads back fine")
        }
    }

    @Test
    fun `a per-root target round-trips every destination it named`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val target = RollbackTarget.PerRoot(
                mapOf(LotId(1) to block(0, 64, 0), LotId(2) to player(2), LotId(4) to block(5, 5, 5))
            )
            stack.jobs.save(RollbackJobRecord(RollbackJobId(2), plan, target, create, destroy))

            assertEquals(target, stack.jobs.find(RollbackJobId(2))!!.target)
        }
    }

    @Test
    fun `a lot that was split still knows where its material went, after a restart`(@TempDir dir: Path) = runTest {
        val chest = block(0, 64, 0)
        val root = LotId(100)
        val leaf = LotId(1)
        val split = RollbackPlan(
            listOf(RollbackStep.Take(leaf, Quantity(3), player(1))),
            rootOf = mapOf(leaf to root),
        )
        val target = RollbackTarget.PerRoot(mapOf(root to chest))

        Stack(dir).use { stack -> stack.jobs.save(RollbackJobRecord(RollbackJobId(9), split, target)) }

        Stack(dir).use { stack ->
            val read = stack.jobs.find(RollbackJobId(9))!!
            // rootOf is gone, as it always was. The destination has to survive without it.
            assertEquals(chest, read.target.destinationFor(read.plan, leaf))
        }
    }

    @Test
    fun `an entity's position survives to the last bit`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            // An entity that comes back a thousandth of a block off is an entity somebody notices
            val exact =
                EntityShape(EntityTypeKey("minecraft:item_frame"), -0.1, 63.99999999, 1.0 / 3.0, 179.5f, -89.25f)
            val steps = listOf(StructureStep.SpawnEntity(at, boat, exact))
            stack.jobs.save(
                RollbackJobRecord(
                    RollbackJobId(3),
                    RollbackPlan(emptyList()),
                    RollbackTarget.PerRoot(emptyMap()),
                    steps
                )
            )

            assertEquals(
                exact,
                (stack.jobs.find(RollbackJobId(3))!!.create.single() as StructureStep.SpawnEntity).shape
            )
        }
    }

    @Test
    fun `a job with no structural half reads back as none, not as a failure`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            stack.jobs.save(RollbackJobRecord(RollbackJobId(4), plan, RollbackTarget.Uniform(player(1))))

            val read = stack.jobs.find(RollbackJobId(4))!!
            assertEquals(emptyList<StructureStep>(), read.create)
            assertEquals(emptyList<StructureStep>(), read.destroy)
        }
    }

    @Test
    fun `the undo stack is newest-first, survives a reopen, and pops`(@TempDir directory: Path) = runTest {
        val first = RollbackJobId(1)
        val second = RollbackJobId(2)

        Stack(directory).use { stack ->
            stack.jobs.save(RollbackJobRecord(first, plan, RollbackTarget.Uniform(player(1))))
            stack.jobs.save(RollbackJobRecord(second, plan, RollbackTarget.Uniform(player(1))))
            assertEquals(listOf(second, first), stack.jobs.undoable(limit = 10), "newest first")
        }

        Stack(directory).use { stack ->
            assertEquals(listOf(second), stack.jobs.undoable(limit = 1), "the stack outlives the process")
            assertEquals(true, stack.jobs.isUndoable(second))

            stack.jobs.markUndone(second)
            assertEquals(false, stack.jobs.isUndoable(second), "an undone job is not offered again")
            assertEquals(listOf(first), stack.jobs.undoable(limit = 10), "undo again walks one further back")

            stack.jobs.markUndone(first)
            assertEquals(emptyList<RollbackJobId>(), stack.jobs.undoable(limit = 10))
        }
    }

    @Test
    fun `halves written apart still read back as one list, across run boundaries`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            fun blocks(from: Int, count: Int) = (from until from + count).map { i ->
                StructureStep.SetBlock(
                    BlockPos(world, i, 70, 0),
                    BlockShape(BlockDataKey("minecraft:stone")),
                    TestShapes.AIR,
                )
            }

            val many = blocks(0, 700)
            val gone = blocks(10_000, 600)
            val record = RollbackJobRecord(RollbackJobId(5), plan, RollbackTarget.Uniform(player(1)), many, gone)
            stack.jobs.begin(record)
            stack.jobs.finish(record, many, gone)

            val read = stack.jobs.find(RollbackJobId(5))!!
            assertEquals(many, read.create)
            assertEquals(gone, read.destroy)
        }
    }

    @Test
    fun `a job that never finished is found again, whole, and is not on the undo stack`(@TempDir dir: Path) =
        runTest {
            Stack(dir).use { stack ->
                val record =
                    RollbackJobRecord(RollbackJobId(6), plan, RollbackTarget.Uniform(player(1)), create, destroy)
                stack.jobs.begin(record)

                val read = stack.jobs.find(RollbackJobId(6))!!
                assertEquals(create, read.create)
                assertEquals(destroy, read.destroy)
                assertFalse(stack.jobs.isUndoable(RollbackJobId(6)))
                assertEquals(listOf(RollbackJobId(6)), stack.jobs.cutShort().keys.toList())
            }
        }

    @Test
    fun `a job's blocks are packed by section and still all come back`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val blocks = (0 until 2).flatMap { s ->
                (0 until 4096).map { i ->
                    StructureStep.SetBlock(
                        BlockPos(world, i and 15, 64 + s * 16 + (i shr 8), (i shr 4) and 15),
                        BlockShape(BlockDataKey("minecraft:stone")),
                        TestShapes.AIR,
                    )
                }
            }.shuffled(Random(7).let { rng -> kotlin.random.Random(rng.nextLong()) })
            val many = blocks + StructureStep.SpawnEntity(
                at,
                boat,
                EntityShape(EntityTypeKey("minecraft:boat"), 1.0, 2.0, 3.0)
            )

            stack.jobs.save(RollbackJobRecord(RollbackJobId(7), plan, RollbackTarget.Uniform(player(1)), many, destroy))

            val read = stack.jobs.find(RollbackJobId(7))!!
            assertEquals(many.size, read.create.size)
            assertEquals(many.toSet(), read.create.toSet())
            assertEquals(destroy, read.destroy)
        }
    }

    @Test
    fun `packing a job's blocks by section costs a fraction of a step apiece`(@TempDir dir: Path) = runTest {
        val packed = dir.resolve("packed")
        val apiece = dir.resolve("apiece")
        fun crater(from: Int, count: Int) = (from until from + count).map { i ->
            StructureStep.SetBlock(
                BlockPos(world, i and 15, 64 + (i shr 8), (i shr 4) and 15),
                BlockShape(BlockDataKey("minecraft:stone")),
                TestShapes.AIR,
            )
        }

        Stack(packed).use { stack ->
            stack.jobs.save(
                RollbackJobRecord(
                    RollbackJobId(1),
                    plan,
                    RollbackTarget.Uniform(player(1)),
                    crater(0, 4096)
                )
            )
        }
        Stack(apiece).use { stack ->
            crater(0, 4096).forEachIndexed { i, step ->
                stack.jobs.save(
                    RollbackJobRecord(
                        RollbackJobId(i + 1L),
                        plan,
                        RollbackTarget.Uniform(player(1)),
                        listOf(step)
                    )
                )
            }
        }

        val packedBytes = bytesIn(packed)
        val apieceBytes = bytesIn(apiece)
        assertTrue(apieceBytes > packedBytes * 5, "$apieceBytes against $packedBytes")
    }


    @Test
    fun `an undone job leaves nothing behind`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val id = RollbackJobId(11)
            val target = RollbackTarget.PerRoot(mapOf(LotId(1) to block(0, 64, 0), LotId(2) to player(2)))
            stack.jobs.save(RollbackJobRecord(id, plan, target, create, destroy))
            val before = bytesIn(dir)

            stack.jobs.markUndone(id)

            assertNull(stack.jobs.find(id), "an undone job is not a job any more")
            assertFalse(stack.jobs.isUndoable(id))
            assertEquals(emptyList<RollbackJobId>(), stack.jobs.undoable(limit = 10))
            assertTrue(bytesIn(dir) >= 0 && before > 0)
            assertEquals(0, keysUnder(stack, Tag.RB_STRUCT[id.raw]))
            assertEquals(0, keysUnder(stack, Tag.RB_STEP[id.raw]))
            assertEquals(0, keysUnder(stack, Tag.RB_TARGET[id.raw]))
        }
    }

    @Test
    fun `the undo stack keeps twenty jobs and forgets the rest entirely`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val depth = RollbackJobs.UNDO_DEPTH
            for (i in 1..depth + 5) {
                stack.jobs.save(
                    RollbackJobRecord(
                        RollbackJobId(i.toLong()),
                        plan,
                        RollbackTarget.Uniform(player(1)),
                        create
                    )
                )
            }

            val stack20 = stack.jobs.undoable(limit = 100)
            assertEquals(depth, stack20.size, "the stack is capped")
            assertEquals(RollbackJobId((depth + 5).toLong()), stack20.first(), "newest first")

            for (i in 1..5) {
                assertNull(stack.jobs.find(RollbackJobId(i.toLong())), "job $i should have been evicted")
                assertEquals(0, keysUnder(stack, Tag.RB_STRUCT[i.toLong()]))
            }
            val kept = stack.jobs.find(RollbackJobId(6))!!
            assertEquals(create, kept.create)
        }
    }

    private suspend fun keysUnder(stack: Stack, prefix: ByteArray): Int = stack.storage.read {
        var n = 0
        scan(prefix).use { cursor -> while (cursor.next()) n++ }
        n
    }

    private fun bytesIn(dir: Path): Long =
        Files.walk(dir).use { paths ->
            paths.filter { Files.isRegularFile(it) }
                .mapToLong { Files.size(it) }
                .sum()
        }

    @Test
    fun `every admin has their own undo stack, the console its own too`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            fun job(id: Long, by: HolderId?) =
                RollbackJobRecord(RollbackJobId(id), plan, RollbackTarget.Uniform(player(1)), by = by)
            stack.jobs.save(job(1, player(2)))
            stack.jobs.save(job(2, player(3)))
            stack.jobs.save(job(3, null))
            stack.jobs.save(job(4, player(2)))

            assertEquals(listOf(RollbackJobId(4), RollbackJobId(1)), stack.jobs.undoableBy(player(2), limit = 5))
            assertEquals(listOf(RollbackJobId(2)), stack.jobs.undoableBy(player(3), limit = 5))
            assertEquals(listOf(RollbackJobId(3)), stack.jobs.undoableBy(null, limit = 5))
            assertEquals(player(3), stack.jobs.find(RollbackJobId(2))!!.by)
            assertNull(stack.jobs.find(RollbackJobId(3))!!.by)
        }
    }

    @Test
    fun `one admin filling their stack evicts only their own oldest`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            stack.jobs.save(
                RollbackJobRecord(
                    RollbackJobId(1),
                    plan,
                    RollbackTarget.Uniform(player(1)),
                    by = player(3)
                )
            )
            for (id in 2L..(2L + RollbackJobs.UNDO_DEPTH)) {
                stack.jobs.save(
                    RollbackJobRecord(
                        RollbackJobId(id),
                        plan,
                        RollbackTarget.Uniform(player(1)),
                        by = player(2)
                    )
                )
            }
            assertEquals(RollbackJobs.UNDO_DEPTH, stack.jobs.undoableBy(player(2), limit = 100).size)
            assertFalse(stack.jobs.isUndoable(RollbackJobId(2)))
            assertTrue(stack.jobs.isUndoable(RollbackJobId(1)))
        }
    }

    @Test
    fun `a job saved before owners were kept is on nobody's stack, the console's included`(@TempDir dir: Path) =
        runTest {
            Stack(dir).use { stack ->
                stack.jobs.save(RollbackJobRecord(RollbackJobId(1), plan, RollbackTarget.Uniform(player(1))))
                stack.storage.write { put(Tag.RB_RECENT[1], ByteArray(0)) }

                assertEquals(emptyList<RollbackJobId>(), stack.jobs.undoableBy(null, limit = 5))
                assertEquals(emptyList<RollbackJobId>(), stack.jobs.undoableBy(player(2), limit = 5))
                assertTrue(stack.jobs.isUndoable(RollbackJobId(1)))
            }
        }

    @Test
    fun `every rollback step variant round-trips`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val steve = player(1)
            val chest = block(0, 64, 0)
            val record = RollbackJobRecord(
                RollbackJobId(3),
                RollbackPlan(
                    listOf(
                        RollbackStep.Unmake(
                            listOf(UnmadeOutput(LotId(10), steve)),
                            listOf(LotContribution(LotId(11), Quantity(4)), LotContribution(LotId(12), Quantity(5))),
                            TxnId(99),
                            steve,
                        ),
                        RollbackStep.Take(LotId(11), Quantity(4), steve),
                        RollbackStep.Mint(LotId(13), Quantity(2), SinkKind.HAZARD),
                        RollbackStep.Debt(LotId(14), Quantity(1), UUID(7, 8)),
                    ),
                ),
                target = RollbackTarget.Uniform(chest),
            )
            stack.jobs.save(record)
            assertEquals(record, stack.jobs.find(RollbackJobId(3)))
            assertNull(stack.jobs.find(RollbackJobId(4)))
        }
    }

    @Test
    fun `a plan with more than ten steps still comes back in order`(@TempDir dir: Path) = runTest {
        Stack(dir).use { stack ->
            val steps = (1..40).map { RollbackStep.Take(LotId(it.toLong()), Quantity(1), player(1)) }
            stack.jobs.save(
                RollbackJobRecord(
                    RollbackJobId(1),
                    RollbackPlan(steps),
                    RollbackTarget.Uniform(block(0, 64, 0))
                )
            )
            val found = stack.jobs.find(RollbackJobId(1))?.plan?.steps.orEmpty()
            assertEquals(steps, found, "step 10 must not sort before step 9")
        }
    }
}
