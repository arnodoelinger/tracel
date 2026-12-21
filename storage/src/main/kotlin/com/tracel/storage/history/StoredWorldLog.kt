package com.tracel.storage.history

import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.Ends
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.lookup.HistoryWalk
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.log.lookup.WorldRows
import com.tracel.model.log.Seq
import com.tracel.model.transaction.Transaction
import com.tracel.model.world.ActionKind
import com.tracel.model.world.BlockPos
import com.tracel.model.world.ChangeSubject
import com.tracel.model.world.EmptyCells
import com.tracel.model.world.WorldChange
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockEdits
import com.tracel.model.world.block.BlockShape
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.capture.RawBlockEdits
import com.tracel.storage.chrono.*
import com.tracel.storage.chrono.lith.Burst
import com.tracel.storage.chrono.lith.Bursts
import com.tracel.storage.chrono.lith.Voids
import com.tracel.storage.chrono.query.Dropped
import com.tracel.storage.chrono.query.columnEnds
import com.tracel.storage.chrono.query.Found
import com.tracel.storage.codec.Extras

/**
 * The world-change log, kept by place: every block and entity change goes into its tile's history, as [Chrono]
 * keeps it, and every lookup is answered from there.
 */
class StoredWorldLog(storage: TracelStorage, chrono: Chrono = Chrono.of(storage)) : AbstractChronoLog(storage, chrono),
    WorldLog {
    private data class CubeKey(val world: WorldId, val x: Int, val cubeY: Int, val z: Int)

    private val mapped = HashSet<CubeKey>()
    private var mappedWindow = Long.MIN_VALUE

    override suspend fun append(change: WorldChange) {
        storage.write {
            val worldId = interning.internWorld(this, change.at.world)
            val [_, x, y, z] = change.at
            val tile = Tile.at(worldId, x, z)
            val cell = Cell.of(x, y, z).packed
            val actor = change.causedBy?.let { interning.internHolder(this, it) } ?: 0
            val kind = ChronoKinds.of(change.cause, change.action)
            val seq = change.seq.raw
            when (val subject = change.subject) {
                is ChangeSubject.Block -> {
                    val writer = chrono.writer(this, Lane.BLOCKS)
                    refuseTwice(this, writer.holds(seq), tile, Lane.BLOCKS, change.seq)
                    writer.add(
                        tile,
                        seq,
                        change.epochMillis,
                        cell,
                        actor,
                        kind,
                        interning.internBlockData(this, subject.before.data),
                        interning.internBlockData(this, subject.after.data),
                        Extras.block(subject.before.extras),
                        Extras.block(subject.after.extras),
                    )
                }

                is ChangeSubject.Entity -> {
                    val writer = chrono.writer(this, Lane.ENTITIES)
                    refuseTwice(this, writer.holds(seq), tile, Lane.ENTITIES, change.seq)
                    writer.addEntity(
                        tile,
                        seq,
                        change.epochMillis,
                        cell,
                        actor,
                        kind,
                        interning.internEntityType(this, subject.type),
                        subject.entity.mostSignificantBits,
                        subject.entity.leastSignificantBits,
                        Extras.shape(subject.before),
                        Extras.shape(subject.after),
                    )
                }
            }
        }
    }

    override suspend fun appendAll(edits: BlockEdits, nextSeqRange: suspend (Int) -> Seq): Int {
        val real = edits.edits.filter { (val before, val after) -> before != after }
        if (real.isEmpty()) return 0
        val base = nextSeqRange(real.size).raw
        storage.write {
            val writer = chrono.writer(this, Lane.BLOCKS)
            val actor = edits.causedBy?.let { interning.internHolder(this, it) } ?: 0
            val kind = ChronoKinds.of(edits.cause, edits.action)
            val order = PlaceOrder.of(real.size, { real[it].at.x }, { real[it].at.y }, { real[it].at.z })
            for ([i, at] in order.withIndex()) {
                (val at1 = at, val before, val after) = real[at]
                val (world, x, y, z) = at1
                writer.add(
                    Tile.at(interning.internWorld(this, world), x, z),
                    base + i,
                    edits.epochMillis,
                    Cell.of(x, y, z).packed,
                    actor,
                    kind,
                    interning.internBlockData(this, before.data),
                    interning.internBlockData(this, after.data),
                    Extras.block(before.extras),
                    Extras.block(after.extras),
                )
            }
        }
        return real.size
    }

    suspend fun appendRaw(raw: RawBlockEdits, nextSeqRange: suspend (Int) -> Seq): Int {
        val n = raw.count
        if (n == 0) return 0
        val base = nextSeqRange(n).raw
        storage.write {
            val writer = chrono.writer(this, Lane.BLOCKS)
            val kind = ChronoKinds.of(raw.cause, raw.action)
            val c = raw.coordinates
            val order = PlaceOrder.of(n, { c[it * 3] }, { c[it * 3 + 1] }, { c[it * 3 + 2] })
            for ([i, at] in order.withIndex()) {
                val x = c[at * 3]
                val y = c[at * 3 + 1]
                val z = c[at * 3 + 2]
                writer.add(
                    Tile.at(raw.worldId, x, z),
                    base + i,
                    raw.epochMillis,
                    Cell.of(x, y, z).packed,
                    raw.causedById,
                    kind,
                    raw.befores[at],
                    raw.afters[at],
                    null,
                    null,
                )
            }
        }
        return n
    }

    override suspend fun noteBurst(world: WorldId, epochMillis: Long, x: Double, y: Double, z: Double) {
        storage.write {
            val burst = Burst(x, y, z)
            put(Bursts.key(interning.internWorld(this, world), epochMillis, burst), Bursts.value(burst))
        }
    }

    override fun wantsEmpty(world: WorldId, epochMillis: Long, x: Int, y: Int, z: Int): Boolean =
        synchronized(mapped) {
            windowOf(epochMillis) != mappedWindow || CubeKey(world, x, Math.floorDiv(y, 16), z) !in mapped
        }

    override suspend fun noteEmpty(world: WorldId, epochMillis: Long, cubes: List<EmptyCells>) {
        val window = windowOf(epochMillis)
        storage.write {
            val worldId = interning.internWorld(this, world)
            synchronized(mapped) {
                if (window != mappedWindow) {
                    mapped.clear()
                    mappedWindow = window
                }
                for (cube in cubes) {
                    val cubeY = Math.floorDiv(cube.y, 16)
                    if (mapped.add(CubeKey(world, cube.x, cubeY, cube.z))) {
                        put(Voids.key(Tile.at(worldId, cube.x, cube.z), epochMillis, cubeY), Voids.value(cube.bits))
                    }
                }
            }
        }
    }

    override suspend fun at(pos: BlockPos, limit: Int): List<WorldChange> = storage.read {
        val worldId = interning.findWorldId(this, pos.world) ?: return@read emptyList()
        val tile = Tile.at(worldId, pos.x, pos.z)
        val cell = Cell.of(pos.x, pos.y, pos.z)
        val reader = chrono.reader(this)
        val found = Lane.WORLD.map { lane -> lane to Found(tile, reader.history(tile, cell, limit, lane)) }
        Changes(interning, this).newestFirst(found, 0, limit)
    }

    override suspend fun query(filter: LookupFilter): List<WorldChange> =
        storage.read { select(this, filter, ends = false) }

    override suspend fun ends(
        filter: LookupFilter,
        follows: (after: BlockShape, before: BlockShape) -> Boolean,
        skip: (seq: Long, action: ActionKind) -> Boolean,
    ): Ends? = storage.read {
        val plan = LookupPlan.of(this, interning, filter) ?: return@read Ends(emptyList(), emptyList(), LongArray(0), 0)
        val reader = chrono.reader(this)
        val changes = Changes(interning, this)
        val blocks = plan.found(reader, Lane.BLOCKS, pieces = true).orEmpty()
        val [ends, seqs, skipped] = columnEnds(blocks, changes, follows, skip) ?: return@read null
        val entities = changes.newestFirst(plan.run(reader, ends = true, only = Lane.ENTITIES), 0, Int.MAX_VALUE)
        Ends(ends, entities, seqs, skipped)
    }

    override suspend fun queryTogether(
        transactions: TransactionLog,
        filter: LookupFilter,
        includeWorld: Boolean,
        structureEnds: Boolean,
        between: ((seq: Long, action: ActionKind) -> Unit)?,
    ): Pair<List<WorldChange>, List<Transaction>> {
        val dropped: Dropped? = between?.let { { seq, kind -> it(seq, ChronoKinds.action(kind)) } }
        val world = if (!includeWorld) emptyList() else storage.read { select(this, filter, structureEnds, dropped) }
        val log = transactions as? StoredTransactionLog ?: return world to transactions.query(filter)
        return world to storage.read { log.select(this, filter, withLots = true) }
    }

    override suspend fun walk(filter: LookupFilter, belowMillis: Long, belowSeq: Long): LogWalk<WorldChange> {
        val plan = storage.read { LookupPlan.of(this, interning, filter) } ?: return LogWalk.empty(storage)
        return LogWalk(storage, plan.walk(chrono, belowMillis, belowSeq)) { hits ->
            val changes = Changes(interning, this)
            hits.map { changes.change(it.lane, it.tile, it.rows, it.r) }
        }
    }

    override suspend fun walkRows(filter: LookupFilter, belowMillis: Long, belowSeq: Long): HistoryWalk<WorldRows> {
        val plan = storage.read { LookupPlan.of(this, interning, filter) }
        return WorldRowsWalk(storage, interning, plan?.walk(chrono, belowMillis, belowSeq))
    }

    private fun windowOf(epochMillis: Long): Long = Math.floorDiv(epochMillis, chrono.settings.windowMillis)

    private fun refuseTwice(unit: StorageUnit, pending: Boolean, tile: Tile, lane: Lane, seq: Seq) {
        check(
            !pending && !chrono.holds(
                unit,
                tile,
                lane,
                seq.raw
            )
        ) { "World change at $seq already appended; the log is append-only." }
    }

    private fun select(unit: StorageUnit, filter: LookupFilter, ends: Boolean, dropped: Dropped? = null): List<WorldChange> {
        val plan = LookupPlan.of(unit, interning, filter) ?: return emptyList()
        return Changes(interning, unit).newestFirst(plan.run(chrono.reader(unit), ends, dropped), filter.offset, filter.limit)
    }
}
