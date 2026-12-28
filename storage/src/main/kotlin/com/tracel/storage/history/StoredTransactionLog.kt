package com.tracel.storage.history

import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.item.namesMaterial
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.model.world.BlockPos
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.chrono.*
import com.tracel.storage.chrono.capsule.CapsuleView
import com.tracel.storage.chrono.query.Found
import com.tracel.storage.chrono.query.NewestWalk
import com.tracel.storage.chrono.query.Sieve
import com.tracel.storage.chrono.query.Spot
import com.tracel.storage.codec.KeyReader
import com.tracel.storage.codec.Keys
import com.tracel.storage.codec.Packed
import com.tracel.storage.codec.Tag
import com.tracel.storage.util.eachRow
import it.unimi.dsi.fastutil.ints.IntOpenHashSet
import it.unimi.dsi.fastutil.ints.IntSet

/**
 * The item log, kept by place: every flow of every transaction is a row in the capsules of the tiles the transaction
 * happened in, or touched through a block it moved items to or from.
 *
 * A transaction that happened nowhere in particular goes to tile zero of world zero. Its home tile keeps it whole; a
 * tile it touches through a block keeps only the flows of that block ([ItemRows.filing]). A transaction found away
 * from home is finished from home before anyone sees it.
 */
class StoredTransactionLog(storage: TracelStorage, chrono: Chrono = Chrono.of(storage)) :
    AbstractChronoLog(storage, chrono), TransactionLog {
    override suspend fun append(transaction: Transaction) {
        storage.write {
            val seq = transaction.seq.raw
            val causedById = transaction.causedBy?.let { interning.internHolder(this, it) } ?: 0
            val at = transaction.at
            val atWorldId = at?.let { interning.internWorld(this, it.world) } ?: 0
            val cell = if (at == null) 0 else Cell.of(at.x, at.y, at.z).packed
            val kindCause = transaction.cause
            val writer = chrono.writer(this, Lane.ITEMS)

            val home = (if (at == null) Tile.of(0, 0, 0) else Tile.at(atWorldId, at.x, at.z)).packed
            fun tileOf(holder: HolderId?): Long? {
                (val world, val x, val z) = holder?.let(::blockOf) ?: return null
                return Tile.at(interning.internWorld(this, world), x, z).packed
            }

            val flows = transaction.flows
            val ids = Array(flows.size) { i ->
                (val itemKey, val source, val destination) = flows[i]
                intArrayOf(
                    interning.internItemKey(this, itemKey), interning.internHolder(this, source),
                    interning.internHolder(this, destination),
                )
            }
            val filing = ItemRows.filing(
                home, flows.size, tileOf(transaction.causedBy),
                { tileOf(flows[it].source) }, { tileOf(flows[it].destination) },
            )
            val lots = ItemRows.lotsByFlow(transaction.lots, flows.size)
            check(!writer.holds(seq) && filing.keys.none { chrono.holds(this, Tile(it), Lane.ITEMS, seq) }) {
                "Transaction ${transaction.id} already appended — the log is append-only."
            }
            for ([tile, indexes] in filing) {
                for (i in indexes) {
                    (val quantity, val kind) = flows[i]
                    writer.addFlow(
                        Tile(tile),
                        seq,
                        transaction.epochMillis,
                        cell,
                        causedById,
                        ItemRows.kindOf(kindCause, kind),
                        ids[i][0],
                        ids[i][1],
                        ids[i][2],
                        i,
                        quantity.raw,
                        transaction.id.raw,
                        lots[i],
                        Tile(home),
                    )
                }
            }
        }
    }

    /**
     * The transaction with [id], found by reading every flow there is, newest first. Nothing asks for a transaction by
     * id while the plugin runs, so there is no index of ids: it would be a row per transaction for a question nobody
     * puts.
     */
    override suspend fun find(id: TxnId): Transaction? = storage.read {
        val found = chrono.reader(this).selectAnywhere(null, Sieve.ALL, Lane.ITEMS)
        val seq = found.firstNotNullOfOrNull { f ->
            f.rows.uuidLow?.let { ids ->
                (0 until f.rows.size).firstOrNull { ids[it] == id.raw }?.let { f.rows.seq[it] }
            }
        }
            ?: return@read null
        transactionsOf(
            this,
            found.map { it ->
                it.tile to it.rows.let { rows ->
                    rows.pick(IntArray(rows.size) { i -> i }.filter { rows.seq[it] == seq }.toIntArray())
                }
            },
            withLots = true
        )[seq]
    }

    override suspend fun lotsAtAll(seqs: List<Seq>): Map<Seq, List<FlowLot>> = storage.read {
        val loaded = loadLots(this, LongArray(seqs.size) { seqs[it].raw })
        val out = HashMap<Seq, List<FlowLot>>(loaded.size)
        for ([seq, lots] in loaded) out[Seq(seq)] = lots
        out
    }

    /**
     * The lots at every sequence in [seqs] that moved any.
     */
    internal fun loadLots(unit: StorageUnit, seqs: LongArray): Map<Long, List<FlowLot>> {
        val found = transactionsOfViews(unit, chrono.holding(unit, Lane.ITEMS, seqs), withLots = true)
        val wanted = seqs.toHashSet()
        val out = HashMap<Long, List<FlowLot>>()
        for ([seq, txn] in found) if (seq in wanted && txn.lots.isNotEmpty()) out[seq] = txn.lots
        return out
    }

    override suspend fun query(filter: LookupFilter): List<Transaction> =
        storage.read { select(this, filter, withLots = false) }

    /**
     * [query] with the lots on every transaction, for a caller that reads them anyway.
     */
    @Suppress("DEPRECATION")
    internal fun select(unit: StorageUnit, filter: LookupFilter, withLots: Boolean): List<Transaction> {
        val ids = interning.idsFor(unit, filter)
        if (ids.matchesNothing) return emptyList()
        val materialIds = itemKeyIdsFor(unit, filter)
        if (materialIds != null && materialIds.isEmpty()) return emptyList()

        val sieve = sieveOf(filter)
        val reader = chrono.reader(unit)
        val found = ArrayList<Found>()
        val region = filter.region
        var walkAll = false
        when {
            region != null -> {
                val worldId = ids.regionWorld ?: return emptyList()
                val tiles = ArrayList<Tile>()
                for (x in region.minTileX..region.maxTileX) for (z in region.minTileZ..region.maxTileZ) tiles += Tile.of(
                    worldId,
                    x,
                    z
                )
                found += reader.select(tiles, sieve, Lane.ITEMS)
            }

            filter.holders.isNotEmpty() -> {
                // A player or an entity is found by its track; a block is a place, and its transactions are in its tile.
                val tiles = LinkedHashSet<Tile>()
                for (holder in filter.holders) {
                    val pos = blockOf(holder)
                    if (pos != null) {
                        interning.findWorldId(unit, pos.world)?.let { tiles += Tile.at(it, pos.x, pos.z) }
                    } else if (holder is HolderId.Player) {
                        interning.findHolderId(unit, holder)
                            ?.let { found += reader.selectAnywhere(it, sieve, Lane.ITEMS) }
                    } else {
                        walkAll = true
                    }
                }
                if (tiles.isNotEmpty()) found += reader.select(tiles, sieve, Lane.ITEMS)
                // Only players are tracked: any other holder is found by reading what there is, newest first.
                if (walkAll) found += reader.selectAnywhere(null, sieve, Lane.ITEMS)
            }

            materialIds != null -> for (item in materialIds) found += reader.selectAnywhere(-item, sieve, Lane.ITEMS)
            else -> found += reader.selectAnywhere(null, sieve, Lane.ITEMS)
        }
        val byTile = found.map { it.tile to it.rows }
        val all = transactionsOf(unit, byTile, withLots)
        val out = all.values.filter { accepts(unit, it, filter, ids, materialIds) }
            .mapNotNull { it.narrowedTo(filter) }
            .sortedByDescending { it.seq.raw }
        val from = filter.offset.coerceAtMost(out.size)
        val to = (from.toLong() + filter.limit).coerceAtMost(out.size.toLong()).toInt()
        return out.subList(from, to)
    }

    /**
     * What [filter] finds, newest first by millis then sequence, below ([belowMillis], [belowSeq]):
     * one walk, read a batch at a time, every transaction whole.
     */
    override suspend fun walk(filter: LookupFilter, belowMillis: Long, belowSeq: Long): LogWalk<Transaction> {
        (val walk = first, val ids = second, val materialIds = third) = storage.read { planWalk(this, filter, belowMillis, belowSeq) } ?: return LogWalk.empty(storage)
        return LogWalk(storage, walk, together = { a, b -> a.seq == b.seq }) { hits ->
            val parts = LinkedHashMap<Rows, Pair<Tile, ArrayList<Int>>>()
            for (hit in hits) parts.getOrPut(hit.rows) { hit.tile to ArrayList() }.second += hit.r
            val made = transactionsOf(this, parts.map { [rows, at] -> at.first to rows.pick(at.second.toIntArray()) }, withLots = false)
            val out = ArrayList<Transaction>()
            var last = Long.MIN_VALUE
            for (hit in hits) {
                if (hit.seq == last) continue
                last = hit.seq
                val txn = made[hit.seq] ?: continue
                if (accepts(this, txn, filter, ids, materialIds)) txn.narrowedTo(filter)?.let { out += it }
            }
            out
        }
    }

    private fun planWalk(
        unit: StorageUnit,
        filter: LookupFilter,
        belowMillis: Long,
        belowSeq: Long,
    ): Triple<NewestWalk, FilterIds, IntSet?>? {
        val ids = interning.idsFor(unit, filter)
        if (ids.matchesNothing) return null
        val materialIds = itemKeyIdsFor(unit, filter)
        if (materialIds != null && materialIds.isEmpty()) return null
        val sieve = sieveOf(filter)
        val region = filter.region
        val regionWorld = ids.regionWorld
        if (region != null && regionWorld == null) return null
        val tiles = LinkedHashSet<Tile>()
        val actors = ArrayList<Int>()
        var everywhere = false
        when {
            region != null -> for (x in region.minTileX..region.maxTileX) for (z in region.minTileZ..region.maxTileZ) {
                tiles += Tile.of(regionWorld!!, x, z)
            }

            filter.holders.isNotEmpty() -> for (holder in filter.holders) {
                val pos = blockOf(holder)
                if (pos != null) {
                    interning.findWorldId(unit, pos.world)?.let { tiles += Tile.at(it, pos.x, pos.z) }
                } else if (holder is HolderId.Player) {
                    interning.findHolderId(unit, holder)?.let { actors += it }
                } else {
                    everywhere = true
                }
            }

            materialIds != null -> {
                val items = materialIds.iterator()
                while (items.hasNext()) actors += -items.nextInt()
            }

            else -> everywhere = true
        }
        val walk = NewestWalk(
            spots = { at, _, _ ->
                val source = chrono.capsules(at)
                val out = ArrayList<Spot>()
                if (everywhere) {
                    source.spots(Lane.ITEMS, null, out)
                } else {
                    for (tile in tiles) source.spots(tile, Lane.ITEMS, out)
                    for (actor in actors) source.spots(Lane.ITEMS, actor, out)
                }
                out
            },
            sieve = sieve,
            belowMillis = belowMillis,
            belowSeq = belowSeq,
        )
        return Triple(walk, ids, materialIds)
    }

    private fun sieveOf(filter: LookupFilter) = Sieve(
        since = filter.since ?: Long.MIN_VALUE,
        until = filter.until ?: Long.MAX_VALUE,
        kinds = { kind -> ItemRows.causeOf(kind).let { (filter.bookkeeping || !it.isBookkeeping) && filter.admitsCause(it) } },
    )

    /**
     * The interned ids of the item keys [filter] asks for: its exact keys, or else its material; `null` for any.
     */
    internal fun itemKeyIdsFor(unit: StorageUnit, filter: LookupFilter): IntSet? {
        if (filter.entityTypes.isNotEmpty()) return IntOpenHashSet()
        val keys = filter.itemKeys
        val materials = filter.materials
        // What matches by reading is the plugin's to turn into keys: none means no items at all
        val named = filter.match != null
        if (named && keys.isEmpty()) return IntOpenHashSet()
        if (keys.isEmpty() && materials.isEmpty()) return null
        val out = IntOpenHashSet()
        unit.eachRow(byteArrayOf(Tag.INTERN_FORWARD.byte, Keys.NS_ITEM_KEY)) { cursor ->
            val key = Packed.decodeItemKey(cursor.value())
            val wanted = key in keys || !named && materials.any { key.material.namesMaterial(it) }
            if (wanted) out.add(KeyReader.u32(cursor.key(), 2))
        }
        return out
    }

    override suspend fun itemKeys(): List<ItemKey> = storage.read {
        val out = ArrayList<ItemKey>()
        eachRow(
            byteArrayOf(
                Tag.INTERN_FORWARD.byte,
                Keys.NS_ITEM_KEY
            )
        ) { cursor -> out += Packed.decodeItemKey(cursor.value()) }
        out
    }

    // region Rows to transactions

    @Suppress("SameParameterValue")
    private fun transactionsOfViews(
        unit: StorageUnit,
        views: List<Pair<Tile, CapsuleView>>,
        withLots: Boolean
    ): Map<Long, Transaction> =
        transactionsOf(unit, views.map { [tile, view] -> tile to view.rows() }, withLots)

    /**
     * Every transaction in [parts], once, however many tiles it was filed in. Flows come back in index order.
     *
     * One seen only away from home is read again at home, where it is whole.
     */
    private fun transactionsOf(
        unit: StorageUnit,
        parts: List<Pair<Tile, Rows>>,
        withLots: Boolean
    ): Map<Long, Transaction> {
        val seen = HashSet<Pair<Long, Int>>()
        val bySeq = LinkedHashMap<Long, ArrayList<Pair<Rows, Int>>>()
        val atHome = HashSet<Long>()
        val away = HashMap<Long, MutableList<Long>>()
        fun take(tile: Tile?, rows: Rows) {
            val aux = rows.aux ?: return
            for (r in 0 until rows.size) {
                val seq = rows.seq[r]
                if (tile != null && seq !in atHome) {
                    val home = Tile.of(aux[2][r], aux[3][r], aux[4][r])
                    if (home == tile) atHome += seq else away.getOrPut(home.packed) { ArrayList() } += seq
                }
                if (!seen.add(seq to aux[1][r])) continue
                bySeq.getOrPut(seq) { ArrayList() } += rows to r
            }
        }
        for ([tile, rows] in parts) take(tile, rows)
        for ([home, seqs] in away) {
            val wanted = seqs.filterTo(HashSet()) { it !in atHome }
            if (wanted.isEmpty()) continue
            val lowest = wanted.min()
            StoredCapsules(unit).tile(Tile(home), Lane.ITEMS) { view ->
                if (view.lastSeq < lowest) return@tile false
                if (view.firstSeq <= wanted.max()) {
                    val rows = view.rows()
                    val keep = (0 until rows.size).filter { rows.seq[it] in wanted }.toIntArray()
                    if (keep.isNotEmpty()) take(null, rows.pick(keep))
                }
                true
            }
        }
        val holders = HashMap<Int, HolderId>()
        fun holder(id: Int): HolderId = holders.getOrPut(id) { interning.resolveHolder(unit, id) }
        val items = HashMap<Int, ItemKey>()
        val out = LinkedHashMap<Long, Transaction>()
        for ([seq, refs] in bySeq) {
            refs.sortBy { [rows, r] -> rows.aux!![1][r] }
            val [first, f] = refs[0]
            val flows = ArrayList<Flow>(refs.size)
            val lots = ArrayList<FlowLot>()
            for ([rows, r] in refs) {
                val index = rows.aux!![1][r]
                flows += Flow(
                    items.getOrPut(rows.before[r]) { interning.resolveItemKey(unit, rows.before[r]) },
                    Quantity(rows.uuidHigh!![r]),
                    holder(rows.after[r]),
                    holder(rows.aux[0][r]),
                    ItemRows.flowKindOf(rows.kind[r]),
                )
                if (withLots) rows.beforeExtrasAt(r)?.let { lots += ItemRows.readLots(index, it) }
            }
            val causedBy = first.actor[f]
            val cell = Cell(first.cell[f])
            out[seq] = Transaction(
                TxnId(first.uuidLow!![f]), Seq(seq), first.millis[f], ItemRows.causeOf(first.kind[f]),
                if (causedBy == 0) null else holder(causedBy), flows, lots,
                at = home(unit, first, f, cell),
            )
        }
        return out
    }

    /**
     * Where the transaction happened: the home tile every copy carries, and the cell in it; `null` for nowhere.
     */
    private fun home(unit: StorageUnit, rows: Rows, i: Int, cell: Cell): BlockPos? {
        val aux = rows.aux!!
        val world = aux[2][i]
        if (world == 0) return null
        val tile = Tile.of(world, aux[3][i], aux[4][i])
        return BlockPos(interning.resolveWorld(unit, world), tile.originX + cell.x, cell.y, tile.originZ + cell.z)
    }

    // endregion

    // region Filter

    private class HolderBlock(val worldId: Int, val x: Int, val y: Int, val z: Int)

    /**
     * This transaction cut down to the items [filter] is about, `null` when none are left.
     * A lot names its flow by index, so those move up with the flows.
     *
     * A craft is never cut: half of it rolled back hands out the ingredients and leaves the result.
     * It stays whole, or goes entirely when it holds something excluded.
     */
    private fun Transaction.narrowedTo(filter: LookupFilter): Transaction? {
        val named = filter.match != null
        val all = !named && filter.materials.isEmpty() && filter.itemKeys.isEmpty()
        if (all && filter.excludedMaterials.isEmpty() && filter.excludedItemKeys.isEmpty()) return this
        fun excluded(key: ItemKey) =
            key in filter.excludedItemKeys || filter.excludedMaterials.any { key.material.namesMaterial(it) }
        if (flows.any { it.kind == FlowKind.TRANSFORM_IN || it.kind == FlowKind.TRANSFORM_OUT }) {
            return takeIf { flows.none { flow -> excluded(flow.itemKey) } }
        }
        val kept = flows.indices.filter { i ->
            val key = flows[i].itemKey
            !excluded(key) && (all || key in filter.itemKeys || !named && filter.materials.any { key.material.namesMaterial(it) })
        }
        if (kept.size == flows.size) return this
        if (kept.isEmpty()) return null
        val moved = kept.withIndex().associate { [new, old] -> old to new }
        return copy(
            flows = kept.map { flows[it] },
            lots = lots.mapNotNull { lot -> moved[lot.flowIndex]?.let { lot.copy(flowIndex = it) } },
        )
    }

    private fun accepts(
        unit: StorageUnit,
        txn: Transaction,
        filter: LookupFilter,
        ids: FilterIds,
        materialIds: IntSet?,
    ): Boolean {
        val touched = ArrayList<HolderId?>(1 + txn.flows.size * 2)
        touched += txn.causedBy
        for ([_, _, source, destination] in txn.flows) {
            touched += source
            touched += destination
        }
        fun idOf(holder: HolderId?): Int = holder?.let { interning.findHolderId(unit, it) } ?: 0
        if (ids.holders.isNotEmpty() && touched.none { idOf(it) in ids.holders }) return false
        if (ids.excluded.isNotEmpty() && touched.any { idOf(it) in ids.excluded }) return false
        if (materialIds != null && txn.flows.none {
                (interning.findItemKeyId(unit, it.itemKey) ?: -1) in materialIds
            }) return false
        val at = txn.at
        fun placeOf(holder: HolderId?): HolderBlock? {
            (val world1 = world, val x, val y, val z) = holder?.let(::blockOf) ?: return null
            val world = interning.findWorldId(unit, world1) ?: return null
            return HolderBlock(world, x, y, z)
        }

        val places = touched.map { placeOf(it) }
        val happened =
            at?.let { (val world, val x, val y, val z) -> interning.findWorldId(unit, world)?.let { HolderBlock(it,
                x,
                y,
                z
            ) } }
        val spots = listOfNotNull(happened) + places.filterNotNull()
        if (ids.world != null && spots.none { it.worldId == ids.world }) return false
        val region = filter.region
        return !(region != null && (ids.regionWorld == null || spots.none {
            it.worldId == ids.regionWorld && region.containsBlock(
                it.x,
                it.y,
                it.z
            )
        }))
    }

    private fun blockOf(holder: HolderId): BlockPos? = when (holder) {
        is HolderId.Block -> BlockPos(holder.world, holder.x, holder.y, holder.z)
        is HolderId.PlacedBlock -> BlockPos(holder.world, holder.x, holder.y, holder.z)
        else -> null
    }

    // endregion
}
