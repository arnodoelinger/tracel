package com.tracel.storage.rollback

import com.tracel.engine.rollback.job.RollbackJobRepository
import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackJobRecord
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackStep
import com.tracel.model.rollback.RollbackTarget
import com.tracel.model.rollback.SaveHandle
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.destinationFor
import com.tracel.model.rollback.eachBlock
import com.tracel.model.rollback.loose
import com.tracel.model.rollback.packed
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockDataKey
import com.tracel.model.world.entity.EntityTypeKey
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.codec.*
import com.tracel.storage.util.eachRow
import java.lang.foreign.MemorySegment

/**
 * A rollback plan, stored one step per record under `rbStep | job | index`.
 */
class StoredRollbackJobRepository(
    private val storage: TracelStorage,
    override val depth: Int = RollbackJobRepository.UNDO_DEPTH,
) : RollbackJobRepository {
    companion {
        private const val CONSOLE = 0
        private const val UNOWNED = -1
        private const val STEPS_PER_RECORD = 512
        private const val BYTES_PER_RECORD = 1 shl 16

        private const val SECTION_FROM = 2

        private const val SECTION_AT = 40
        private const val PLACE_AT = 28
        private const val STEP = (1L shl PLACE_AT) - 1

        /**
         * Writes [parts] in runs of at most [STEPS_PER_RECORD] and [BYTES_PER_RECORD], calling [write] for each run.
         */
        private inline fun runs(parts: List<ByteArray>, write: (Int, ByteArray) -> Unit) {
            var index = 0
            var from = 0
            while (from < parts.size) {
                var until = from
                var bytes = 5
                // Always takes at least one, so a single oversized part still gets written
                while (until < parts.size && until - from < STEPS_PER_RECORD && bytes < BYTES_PER_RECORD) {
                    bytes += 4 + parts[until].size
                    until++
                }
                write(index++, Scalar.packed(parts.subList(from, until)))
                from = until
            }
        }
    }

    override suspend fun save(record: RollbackJobRecord) {
        finish(begin(record), record.destroy)
    }

    override suspend fun begin(record: RollbackJobRecord): SaveHandle {
        var runsWritten = 0
        storage.write {
            val target = record.target
            if (target is RollbackTarget.PerRoot) {
                // Written per (!) leaf lot, already resolved through the plan's rootOf, rather than
                // per root. rootOf is derived at planning time and is not on disk, so a record
                // read back after a restart cannot resolve a leaf to its root — and every lot the
                // plan actually steps on is a leaf. Storing the answer instead of the question
                // is what makes undoing a split rollback possible at all.
                for (lot in record.plan.rootOf.keys + target.byRoot.keys) {
                    val holder = runCatching { target.destinationFor(record.plan, lot) }.getOrNull() ?: continue
                    put(
                        Tag.RB_TARGET[record.id.raw, lot.raw],
                        Scalar.int(storage.interning.internHolder(this, holder)),
                    )
                }
            }

            runs(record.plan.steps.map { step ->
                Rollback.step(step) { holder ->
                    storage.interning.internHolder(
                        this,
                        holder
                    )
                }
            }) { index, packed ->
                put(Tag.RB_STEP[record.id.raw, index], packed)
            }

            // Create first, destroy after, one contiguous run — the header's counts are the
            // boundary, so reading them back is a single prefix scan and a split.
            runs(structureRuns(this, record.create)) { index, packed ->
                put(Tag.RB_STRUCT[record.id.raw, index], packed)
                runsWritten = index + 1
            }

            // The ledger already moved: a crash before finish must still leave something to undo,
            // even if it cannot put back what the contested pass had yet to remove.
            putHeader(record, destroyCount = 0)
            put(Tag.RB_RECENT[record.id.raw], ownerValue(record.by))
            evictPastDepth(ownerValue(record.by))
        }
        return SaveHandle(record, runsWritten)
    }

    override suspend fun finish(handle: SaveHandle, destroy: List<StructureStep>) {
        val record = handle.record
        storage.write {
            if (!exists(Tag.RB_JOB[record.id.raw])) return@write
            runs(structureRuns(this, destroy)) { index, packed ->
                put(Tag.RB_STRUCT[record.id.raw, handle.fromRun + index], packed)
            }
            putHeader(record, destroyCount = destroy.size)
        }
    }

    override suspend fun undoable(limit: Int): List<RollbackJobId> = storage.read {
        val out = ArrayList<RollbackJobId>(limit)

        scan(Tag.RB_RECENT.prefix).use { cursor ->
            while (out.size < limit && cursor.next()) {
                out += RollbackJobId(Keys.invert(KeyReader.u64(cursor.key(), 1)))
            }
        }
        out
    }

    override suspend fun undoableBy(by: HolderId?, limit: Int): List<RollbackJobId> = storage.read {
        val out = ArrayList<RollbackJobId>(limit)
        val owner = if (by == null) CONSOLE else storage.interning.findHolderId(this, by) ?: return@read out
        scan(Tag.RB_RECENT.prefix).use { cursor ->
            while (out.size < limit && cursor.next()) {
                if (ownerOf(cursor.value()) != owner) continue
                out += RollbackJobId(Keys.invert(KeyReader.u64(cursor.key(), 1)))
            }
        }
        out
    }

    override suspend fun isUndoable(id: RollbackJobId): Boolean = storage.read { exists(Tag.RB_RECENT[id.raw]) }

    override suspend fun markUndone(id: RollbackJobId) {
        storage.write { forget(id) }
    }

    override suspend fun find(id: RollbackJobId): RollbackJobRecord? = storage.read {
        val header = get(Tag.RB_JOB[id.raw]) ?: return@read null
        val uniformHolder = RbJob.restoreTo[header]
        val target = if (uniformHolder != 0) {
            RollbackTarget.Uniform(storage.interning.resolveHolder(this, uniformHolder))
        } else {
            val byLot = mutableMapOf<LotId, HolderId>()
            eachRow(Tag.RB_TARGET[id.raw]) { cursor ->
                val lot = LotId(KeyReader.u64(cursor.key(), 9))
                byLot[lot] = storage.interning.resolveHolder(this, Scalar.asInt(cursor.value()))
            }
            RollbackTarget.PerRoot(byLot)
        }
        val steps = ArrayList<RollbackStep>(RbJob.stepCount[header])
        eachRow(Tag.RB_STEP[id.raw]) { cursor ->
            Scalar.forEachPacked(cursor.value()) { part ->
                steps += Rollback.decodeStep(part) { holderId -> storage.interning.resolveHolder(this, holderId) }
            }
        }
        val structure = ArrayList<StructureStep>(RbJob.createCount[header] + RbJob.destroyCount[header])
        eachRow(Tag.RB_STRUCT[id.raw]) { cursor ->
            Scalar.forEachPacked(cursor.value()) { part ->
                Rollback.decodeStructureInto(
                    part,
                    { worldId -> storage.interning.resolveWorld(this, worldId) },
                    { dataId -> storage.interning.resolveBlockData(this, dataId) },
                    { typeId -> storage.interning.resolveEntityType(this, typeId) },
                    structure,
                )
            }
        }
        val createCount = RbJob.createCount[header]
        val by = get(Tag.RB_RECENT[id.raw])?.let(::ownerOf)?.takeIf { it > CONSOLE }
            ?.let { storage.interning.resolveHolder(this, it) }

        RollbackJobRecord(
            id,
            RollbackPlan(steps),
            target,
            structure.take(createCount),
            structure.drop(createCount),
            RbJob.targetTime(header),
            RbJob.executedAt(header),
            by,
        )
    }

    private fun StorageUnit.putHeader(record: RollbackJobRecord, destroyCount: Int) {
        val uniformHolder = when (val target = record.target) {
            is RollbackTarget.Uniform -> storage.interning.internHolder(this, target.holder)
            is RollbackTarget.PerRoot -> 0
        }
        put(
            Tag.RB_JOB[record.id.raw],
            RbJob.of(
                uniformHolder, record.plan.steps.size, record.create.size, destroyCount,
                record.targetTimeMillis ?: 0L, record.targetTimeMillis != null, record.executedAtMillis,
            ),
        )
    }

    private fun structureRuns(unit: StorageUnit, steps: List<StructureStep>): List<ByteArray> {
        val worldOf = { world: WorldId -> storage.interning.internWorld(unit, world) }
        val typeOf = { type: EntityTypeKey -> storage.interning.internEntityType(unit, type) }
        val ids = HashMap<String, Int>()
        val dataOf = { data: BlockDataKey -> ids.getOrPut(data.value) { storage.interning.internBlockData(unit, data) } }

        val [blocks, others] = steps.loose().partition { it is StructureStep.SetBlock }
        val tiles = groupByTile(Joined.of(steps.packed() + listOf(blocks))) { it.at }
        val most = tiles.maxOfOrNull { it.size } ?: 0
        val order = LongArray(most)
        val targets = IntArray(most)
        val expecteds = IntArray(most)
        val dressed = BooleanArray(most)
        val positions = IntArray(minOf(most, Section.POSITIONS))
        val target = IntArray(positions.size)
        val expected = IntArray(positions.size)

        val out = ArrayList<ByteArray>()
        for (tile in tiles) {
            var n = 0
            tile.eachBlock { _, x, y, z, (val data, val extras), (val data1 = data, val extras1 = extras) ->
                order[n] = ((y shr 4).toLong() shl SECTION_AT) or (Section.position(x, y, z).toLong() shl PLACE_AT) or n.toLong()
                targets[n] = dataOf(data)
                expecteds[n] = dataOf(data1)
                dressed[n] = extras != null || extras1 != null
                n++
            }
            order.sort(0, n)

            (val world, val x, val z) = tile.first().at
            var from = 0
            while (from < n) {
                val extras = ArrayList<SectionExtras>(0)
                var count = 0
                while (from + count < n && order[from + count] shr SECTION_AT == order[from] shr SECTION_AT) {
                    val place = (order[from + count] ushr PLACE_AT).toInt() and (Section.POSITIONS - 1)
                    if (count > 0 && positions[count - 1] == place) break
                    val i = (order[from + count] and STEP).toInt()
                    positions[count] = place
                    target[count] = targets[i]
                    expected[count] = expecteds[i]
                    if (dressed[i]) {
                        (val was = target, val now = expected) = tile[i] as StructureStep.SetBlock
                        extras += SectionExtras(count, Extras.block(was.extras), Extras.block(now.extras))
                    }
                    count++
                }
                out += if (count < SECTION_FROM) {
                    Rollback.structureStep(tile[(order[from] and STEP).toInt()], worldOf, dataOf, typeOf)
                } else Section.structure(
                    worldOf(world), x shr 4, (order[from] shr SECTION_AT).toInt(), z shr 4,
                    positions, count, target, expected, extras,
                )
                from += count
            }
        }
        for (step in others) out += Rollback.structureStep(step, worldOf, dataOf, typeOf)
        return out
    }

    private fun StorageUnit.ownerValue(by: HolderId?): ByteArray =
        Scalar.int(if (by == null) CONSOLE else storage.interning.internHolder(this, by))

    private fun ownerOf(value: MemorySegment): Int =
        if (value.byteSize() < Int.SIZE_BYTES) UNOWNED else Scalar.asInt(value)

    private fun StorageUnit.forget(id: RollbackJobId) {
        val doomed = ArrayList<ByteArray>()
        val prefixes = listOf(
            Tag.RB_STEP[id.raw], Tag.RB_STRUCT[id.raw], Tag.RB_TARGET[id.raw],
            Tag.APPLIED[Keys.PROGRESS_ROLLBACK, id.raw], Tag.APPLIED[Keys.PROGRESS_INVOLUTION, id.raw],
        )
        for (prefix in prefixes) {
            eachRow(prefix) { cursor -> doomed += cursor.key() }
        }
        doomed.forEach(::delete)
        delete(Tag.RB_JOB[id.raw])
        delete(Tag.RB_RECENT[id.raw])
    }

    private fun StorageUnit.evictPastDepth(owner: ByteArray) {
        val doomed = ArrayList<RollbackJobId>()
        val mine = Scalar.asInt(MemorySegment.ofArray(owner))
        var seen = 0
        eachRow(Tag.RB_RECENT.prefix) { cursor ->
            if (ownerOf(cursor.value()) != mine) return@eachRow
            seen++
            if (seen > depth) {
                doomed += RollbackJobId(Keys.invert(cursor.keyU64(1)))
            }
        }
        for (id in doomed) forget(id)
    }
}
