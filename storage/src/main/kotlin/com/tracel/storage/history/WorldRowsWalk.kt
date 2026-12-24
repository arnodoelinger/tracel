package com.tracel.storage.history

import com.tracel.annotations.Locked
import com.tracel.engine.log.lookup.HistoryWalk
import com.tracel.engine.log.lookup.WorldRows
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.ChangeSubject
import com.tracel.engine.model.world.WorldChange
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.storage.Interning
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.chrono.Cell
import com.tracel.storage.chrono.Changes
import com.tracel.storage.chrono.ChronoKinds
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.query.NewestWalk
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class WorldRowsWalk(
    private val storage: TracelStorage,
    private val interning: Interning,
    private val walk: NewestWalk?,
) : HistoryWalk<WorldRows> {
    internal val lock = Mutex()
    private var holders = arrayOfNulls<HolderId>(64)
    private var blocks = arrayOfNulls<BlockDataKey>(256)
    private var worlds = arrayOfNulls<WorldId>(8)

    override suspend fun next(max: Int): List<WorldRows> = nextRows(max)

    @Locked
    internal suspend fun nextRowsLocked(max: Int): List<WorldRows> {
        val walk = walk ?: return emptyList()
        return storage.read { batch(this, walk, max) }
    }

    private fun batch(unit: StorageUnit, walk: NewestWalk, max: Int): List<WorldRows> {
        var cap = minOf(max, FIRST)
        var seq = LongArray(cap)
        var millis = LongArray(cap)
        var kin = LongArray(cap * 2)
        var tiles = LongArray(cap)
        var cells = IntArray(cap)
        var whole = arrayOfNulls<WorldChange>(cap)
        var changes: Changes? = null
        var n = 0
        walk.next(unit, max) { lane, tile, rows, r ->
            if (n == cap) {
                cap = minOf(max, cap * 2)
                seq = seq.copyOf(cap)
                millis = millis.copyOf(cap)
                kin = kin.copyOf(cap * 2)
                tiles = tiles.copyOf(cap)
                cells = cells.copyOf(cap)
                whole = whole.copyOf(cap)
            }
            seq[n] = rows.seq[r]
            millis[n] = rows.millis[r]
            if (lane == Lane.BLOCKS && rows.beforeExtrasAt(r) == null && rows.afterExtrasAt(r) == null) {
                val actor = rows.actor[r]
                val before = rows.before[r]
                val after = rows.after[r]
                if (actor != 0) holder(unit, actor)
                block(unit, before)
                block(unit, after)
                world(unit, tile.world)
                kin[2 * n] = (actor.toLong() shl 32) or rows.kind[r].toLong()
                kin[2 * n + 1] = (before.toLong() shl 32) or (after.toLong() and 0xFFFF_FFFFL)
                tiles[n] = tile.packed
                cells[n] = rows.cell[r]
            } else {
                kin[2 * n] = WorldRows.NO_KIN
                whole[n] = (changes ?: Changes(interning, unit).also { changes = it }).change(lane, tile, rows, r)
            }
            n++
        }
        if (n == 0) return emptyList()
        val holders = holders
        val blocks = blocks
        val worlds = worlds
        val made = whole
        val k = kin
        val t = tiles
        val c = cells
        val s = seq
        val m = millis
        return listOf(WorldRows(n, s, m, k) { i ->
            made[i] ?: run {
                val kind = (k[2 * i] and 0xFFFF_FFFFL).toInt()
                val actor = (k[2 * i] ushr 32).toInt()
                val tile = Tile(t[i])
                val cell = Cell(c[i])
                WorldChange(
                    Seq(s[i]), ChronoKinds.action(kind), ChronoKinds.cause(kind),
                    if (actor == 0) null else holders[actor], m[i],
                    BlockPos(worlds[tile.world]!!, tile.originX + cell.x, cell.y, tile.originZ + cell.z),
                    ChangeSubject.Block(
                        BlockShape(blocks[(k[2 * i + 1] ushr 32).toInt()]!!),
                        BlockShape(blocks[k[2 * i + 1].toInt()]!!),
                    ),
                )
            }
        })
    }

    private fun holder(unit: StorageUnit, id: Int) {
        if (id < holders.size && holders[id] != null) return
        if (id >= holders.size) holders = holders.copyOf(grown(holders.size, id))
        holders[id] = interning.resolveHolder(unit, id)
    }

    private fun block(unit: StorageUnit, id: Int) {
        if (id < blocks.size && blocks[id] != null) return
        if (id >= blocks.size) blocks = blocks.copyOf(grown(blocks.size, id))
        blocks[id] = interning.resolveBlockData(unit, id)
    }

    private fun world(unit: StorageUnit, id: Int) {
        if (id < worlds.size && worlds[id] != null) return
        if (id >= worlds.size) worlds = worlds.copyOf(grown(worlds.size, id))
        worlds[id] = interning.resolveWorld(unit, id)
    }

    companion {
        private const val FIRST = 4096

        private fun grown(size: Int, id: Int): Int {
            var cap = size
            while (cap <= id) cap *= 2
            return cap
        }
    }
}
