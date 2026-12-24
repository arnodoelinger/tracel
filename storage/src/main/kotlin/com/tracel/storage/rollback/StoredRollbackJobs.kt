package com.tracel.storage.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackJobRecord
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.destinationFor
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.model.rollback.packed
import com.tracel.engine.model.rollback.sameAs
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.job.RollbackStatus
import com.tracel.engine.rollback.structure.groupByTile
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.codec.*
import com.tracel.storage.util.eachRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.lang.foreign.MemorySegment

/**
 * A rollback plan, stored one step per record under `rbStep | job | index`.
 */
class StoredRollbackJobs(
    private val storage: TracelStorage,
    override val depth: Int = RollbackJobs.UNDO_DEPTH,
) : RollbackJobs {
    companion {
        private val ENCODING = Dispatchers.Default.limitedParallelism(maxOf(1, Runtime.getRuntime().availableProcessors() / 3))

        private const val CONSOLE = 0
        private const val UNOWNED = -1
        private const val STEPS_PER_RECORD = 512
        private const val BYTES_PER_RECORD = 1 shl 16
        private const val TILES_AT_ONCE = 8
        private const val STATUS_BITS = 3
        private const val STATUS = (1 shl STATUS_BITS) - 1
        private const val SECTION_FROM = 2
        private const val SECTION_SHIFT = 12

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
        begin(record)
        finish(record, record.create, record.destroy)
    }

    override suspend fun begin(record: RollbackJobRecord) {
        val create = encoded(record.create)
        val destroy = encoded(record.destroy)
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
            putStructure(record.id, create, destroy)
            putHeader(record)
            put(Tag.RB_OPEN[record.id.raw], opened(RollbackStatus.BEGUN, ownerOf(record.by)))
        }
    }

    override suspend fun rehearse(steps: List<StructureStep>) {
        encoded(steps)
    }

    override suspend fun ready(id: RollbackJobId) = storage.write { moveTo(id, RollbackStatus.READY) }

    override suspend fun finish(planned: RollbackJobRecord, create: List<StructureStep>, destroy: List<StructureStep>) {
        val asPlanned = create.sameAs(planned.create) && destroy.sameAs(planned.destroy)
        val done = if (asPlanned) null else encoded(create) to encoded(destroy)
        val id = planned.id
        storage.write {
            if (!exists(Tag.RB_JOB[id.raw])) return@write
            if (done != null) {
                deleteUnder(Tag.RB_STRUCT[id.raw])
                putStructure(id, done.first, done.second)
                putHeader(planned.copy(create = create, destroy = destroy))
            }
            put(Tag.RB_RECENT[id.raw], ownerValue(planned.by))
            evictPastDepth(ownerValue(planned.by))
            put(Tag.RB_OPEN[id.raw], opened(RollbackStatus.DONE, ownerOf(planned.by)))
        }
    }

    override suspend fun undoing(id: RollbackJobId) = storage.write { moveTo(id, RollbackStatus.UNDOING) }

    override suspend fun stays(id: RollbackJobId) = storage.write { moveTo(id, RollbackStatus.DONE) }

    override suspend fun undone(id: RollbackJobId) = storage.write {
        moveTo(id, RollbackStatus.UNDONE)
        delete(Tag.RB_RECENT[id.raw])
    }

    override suspend fun settled(id: RollbackJobId, status: RollbackStatus) {
        storage.write {
            if (get(Tag.RB_OPEN[id.raw])?.let(::statusIn) != status) return@write
            if (status == RollbackStatus.UNDONE) forget(id) else delete(Tag.RB_OPEN[id.raw])
        }
    }

    override suspend fun cutShort(): Map<RollbackJobId, RollbackStatus> = storage.read {
        val out = LinkedHashMap<RollbackJobId, RollbackStatus>()
        eachRow(Tag.RB_OPEN.prefix) { cursor ->
            out[RollbackJobId(cursor.keyU64(1))] = statusIn(cursor.value())
        }
        out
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
        val structure = StructureReading(
            createCount = RbJob.createCount[header],
            world = { storage.interning.resolveWorld(this, it) },
            blockData = { storage.interning.resolveBlockData(this, it) },
            entityType = { storage.interning.resolveEntityType(this, it) },
        )
        eachRow(Tag.RB_STRUCT[id.raw]) { cursor ->
            Scalar.forEachPacked(cursor.value(), structure::read)
        }
        val [create, destroy] = structure.all()
        val owner = get(Tag.RB_RECENT[id.raw])?.let(::ownerOf)
            ?: get(Tag.RB_OPEN[id.raw])?.let(::ownerIn)
        val by = owner?.takeIf { it > CONSOLE }
            ?.let { storage.interning.resolveHolder(this, it) }

        RollbackJobRecord(
            id,
            RollbackPlan(steps),
            target,
            create,
            destroy,
            RbJob.targetTime(header),
            RbJob.executedAt(header),
            by,
        )
    }

    private fun StorageUnit.moveTo(id: RollbackJobId, status: RollbackStatus) {
        val owner = get(Tag.RB_OPEN[id.raw])?.let(::ownerIn)
            ?: get(Tag.RB_RECENT[id.raw])?.let(::ownerOf)?.coerceAtLeast(CONSOLE)
            ?: CONSOLE
        put(Tag.RB_OPEN[id.raw], opened(status, owner))
    }

    private fun StorageUnit.putStructure(id: RollbackJobId, create: Encoded, destroy: Encoded) {
        runs(create.rows(this) + destroy.rows(this)) { index, packed -> put(Tag.RB_STRUCT[id.raw, index], packed) }
    }

    private fun opened(status: RollbackStatus, owner: Int): ByteArray = Scalar.int((owner shl STATUS_BITS) or status.ordinal)

    private fun statusIn(open: MemorySegment): RollbackStatus = RollbackStatus.entries[Scalar.asInt(open) and STATUS]

    private fun ownerIn(open: MemorySegment): Int = Scalar.asInt(open) ushr STATUS_BITS

    private fun StorageUnit.putHeader(record: RollbackJobRecord) {
        val uniformHolder = when (val target = record.target) {
            is RollbackTarget.Uniform -> storage.interning.internHolder(this, target.holder)
            is RollbackTarget.PerRoot -> 0
        }
        put(
            Tag.RB_JOB[record.id.raw],
            RbJob.of(
                uniformHolder, record.plan.steps.size, record.create.size, record.destroy.size,
                record.targetTimeMillis ?: 0L, record.targetTimeMillis != null, record.executedAtMillis,
            ),
        )
    }

    private fun StorageUnit.names(steps: List<StructureStep>): Names {
        val names = Names()
        fun add(shape: BlockShape) {
            val data = shape.data.value
            if (data !in names.data) names.data[data] = storage.interning.internBlockData(this, shape.data)
        }

        fun add(world: WorldId) {
            if (world !in names.worlds) names.worlds[world] = storage.interning.internWorld(this, world)
        }
        for (tile in steps.packed()) {
            add(tile.world)
            tile.shapes.forEach(::add)
        }
        for (step in steps.loose()) {
            add(step.at.world)
            if (step !is StructureStep.SetBlock) continue
            add(step.target)
            add(step.expected)
        }
        return names
    }

    private suspend fun encoded(steps: List<StructureStep>): Encoded {
        val names = storage.write { names(steps) }
        val [blocks, others] = steps.loose().partition { it is StructureStep.SetBlock }
        val tiles = groupByTile(Joined.of(steps.packed() + listOf(blocks))) { it.at }
        val rows = withContext(ENCODING) {
            tiles.chunked(TILES_AT_ONCE).map { some -> async { rowsOf(some, names) } }.awaitAll().flatten()
        }
        return Encoded(steps, names, tiles, others, rows)
    }

    private class Names {
        val data = HashMap<String, Int>()
        val worlds = HashMap<WorldId, Int>()

        fun same(other: Names): Boolean = data == other.data && worlds == other.worlds
    }

    private inner class Encoded(
        private val steps: List<StructureStep>,
        private val names: Names,
        private val tiles: List<List<StructureStep>>,
        private val others: List<StructureStep>,
        private val rows: List<ByteArray>,
    ) {
        fun rows(unit: StorageUnit): List<ByteArray> {
            val now = unit.names(steps)
            // A store replaced in between has numbered everything anew
            val blocks = if (now.same(names)) rows else rowsOf(tiles, now)
            return blocks + others.map { step ->
                Rollback.structureStep(
                    step,
                    { storage.interning.internWorld(unit, it) },
                    { storage.interning.internBlockData(unit, it) },
                    { storage.interning.internEntityType(unit, it) },
                )
            }
        }
    }

    private fun rowsOf(tiles: List<List<StructureStep>>, names: Names): List<ByteArray> {
        val positions = IntArray(Section.POSITIONS)
        val target = IntArray(Section.POSITIONS)
        val expected = IntArray(Section.POSITIONS)

        val out = ArrayList<ByteArray>()
        for (tile in tiles) {
            val blocks = tile as? PackedBlocks ?: PackedBlocks.of(tile.filterIsInstance<StructureStep.SetBlock>())
            val world = names.worlds.getValue(blocks.world)
            val ids = IntArray(blocks.shapes.size) { names.data.getValue(blocks.shapes[it].data.value) }
            val dressed = BooleanArray(ids.size) { blocks.shapes[it].extras != null }

            var from = 0
            while (from < blocks.size) {
                val height = blocks.cell(from) shr SECTION_SHIFT
                val extras = ArrayList<SectionExtras>(0)
                var count = 0
                while (from + count < blocks.size) {
                    val i = from + count
                    val cell = blocks.cell(i)
                    if (cell shr SECTION_SHIFT != height || count > 0 && cell == blocks.cell(i - 1)) break
                    val becomes = blocks.targetSlot(i)
                    val was = blocks.expectedSlot(i)
                    positions[count] = cell and (Section.POSITIONS - 1)
                    target[count] = ids[becomes]
                    expected[count] = ids[was]
                    if (dressed[becomes] || dressed[was]) {
                        extras += SectionExtras(
                            index = count,
                            before = Extras.block(blocks.shapes[becomes].extras),
                            after = Extras.block(blocks.shapes[was].extras),
                        )
                    }
                    count++
                }
                out += if (count < SECTION_FROM) {
                    Rollback.structureStep(
                        step = blocks[from],
                        worldId = { world },
                        blockDataId = { names.data.getValue(it.value) },
                        entityTypeId = { error("$it is no block") },
                    )
                } else Section.structure(
                    world = world,
                    sectionX = blocks.tileX,
                    sectionY = height,
                    sectionZ = blocks.tileZ,
                    positions = positions,
                    count = count,
                    target = target,
                    expected = expected,
                    extras = extras,
                )
                from += count
            }
        }
        return out
    }

    private fun StorageUnit.ownerOf(by: HolderId?): Int =
        if (by == null) CONSOLE else storage.interning.internHolder(this, by)

    private fun StorageUnit.ownerValue(by: HolderId?): ByteArray = Scalar.int(ownerOf(by))

    private fun ownerOf(value: MemorySegment): Int =
        if (value.byteSize() < Int.SIZE_BYTES) UNOWNED else Scalar.asInt(value)

    private fun StorageUnit.forget(id: RollbackJobId) {
        val prefixes = listOf(
            Tag.RB_STEP[id.raw], Tag.RB_STRUCT[id.raw], Tag.RB_TARGET[id.raw],
            Tag.APPLIED[Keys.PROGRESS_ROLLBACK, id.raw], Tag.APPLIED[Keys.PROGRESS_INVOLUTION, id.raw],
        )
        prefixes.forEach { deleteUnder(it) }
        delete(Tag.RB_JOB[id.raw])
        delete(Tag.RB_RECENT[id.raw])
        delete(Tag.RB_OPEN[id.raw])
    }

    private fun StorageUnit.deleteUnder(prefix: ByteArray) {
        val doomed = ArrayList<ByteArray>()
        eachRow(prefix) { cursor -> doomed += cursor.key() }
        doomed.forEach(::delete)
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
