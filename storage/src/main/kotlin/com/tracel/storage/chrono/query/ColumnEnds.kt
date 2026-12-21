package com.tracel.storage.chrono.query

import com.tracel.engine.log.BlockEnds
import com.tracel.model.world.ActionKind
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.packCell
import com.tracel.storage.chrono.Cell
import com.tracel.storage.chrono.ChronoKinds
import com.tracel.storage.chrono.Changes
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.hash.IntIndex
import com.tracel.storage.util.eachTask
import it.unimi.dsi.fastutil.longs.LongArrayList

private val scratch = ThreadLocal.withInitial { Scratch() }

private const val PARALLEL_TILES = 8
private const val XZ_LIMIT = 1 shl 25
private const val Y_LIMIT = 1 shl 11

internal fun columnEnds(
    found: List<Found>,
    changes: Changes,
    follows: (after: BlockShape, before: BlockShape) -> Boolean,
    skip: (Long, ActionKind) -> Boolean,
): Triple<List<BlockEnds>, LongArray, Int>? {
    val byTile = found.groupBy { it.tile.packed }.values.toList()
    val tiles = arrayOfNulls<TileEnds>(byTile.size)
    val one = { t: Int -> tiles[t] = tileEnds(byTile[t][0].tile, byTile[t].map { it.rows }, skip) }
    if (byTile.size >= PARALLEL_TILES) eachTask(byTile.size, one) else for (t in byTile.indices) one(t)
    val known = HashMap<Long, Boolean>()
    for (t in tiles) t!!.breakRuns { after, before ->
        known.getOrPut((after.toLong() shl 32) or before.toLong()) {
            follows(changes.shape(after, null), changes.shape(before, null))
        }
    }

    var kept = 0
    var skipped = 0
    for (t in tiles) {
        kept += t!!.kept
        skipped += t.skipped
    }
    val seqs = LongArray(kept)
    var at = 0
    for (t in tiles) {
        t!!.seqs.copyInto(seqs, at, 0, t.kept)
        at += t.kept
    }

    val byWorld = tiles.filterNotNull().filter { it.cells.isNotEmpty() }
        .groupBy { it.tile.world }
        .mapValues { [_, list] -> list.sortedWith(compareBy({ it.tile.x }, { it.tile.z })) }
    val shapes = ArrayList<BlockShape>()
    val plainIds = IntIndex(64)
    var plainSlot = IntArray(64)
    val withExtras = HashMap<BlockShape, Int>()
    fun slotOf(id: Int, extras: ByteArray?): Int {
        if (extras == null || extras.isEmpty()) {
            val known = plainIds.size
            val i = plainIds.add(id)
            if (i == known) {
                if (i == plainSlot.size) plainSlot = plainSlot.copyOf(i shl 1)
                plainSlot[i] = shapes.size
                shapes += changes.shape(id, null)
            }
            return plainSlot[i]
        }
        val shape = changes.shape(id, extras)
        return withExtras.getOrPut(shape) { shapes.size.also { shapes += shape } }
    }

    val out = ArrayList<BlockEnds>(byWorld.size)
    for ([_, list] in byWorld) {
        val world: WorldId = changes.world(list[0].tile)
        val size = list.sumOf { it.cells.size }
        val cells = LongArray(size)
        val ob = IntArray(size)
        val oa = IntArray(size)
        val nb = IntArray(size)
        val na = IntArray(size)
        var i = 0
        for (t in list) {
            val tile = t.tile
            for (key in t.cells) {
                val cell = Cell((key shr 32).toInt())
                val c = key.toInt()
                val x = tile.originX + cell.x
                val y = cell.y
                val z = tile.originZ + cell.z
                if (x < -XZ_LIMIT || x >= XZ_LIMIT || z < -XZ_LIMIT || z >= XZ_LIMIT || y < -Y_LIMIT || y >= Y_LIMIT) return null
                cells[i] = packCell(x, y, z)
                val o = t.oldest[c]
                val n = t.newest[c]
                val oldRows = t.parts[(o ushr 32).toInt()]
                val or = o.toInt()
                ob[i] = slotOf(oldRows.before[or], oldRows.beforeExtrasAt(or))
                oa[i] = slotOf(oldRows.after[or], oldRows.afterExtrasAt(or))
                if (n == o) {
                    nb[i] = ob[i]
                    na[i] = oa[i]
                } else {
                    val newRows = t.parts[(n ushr 32).toInt()]
                    val nr = n.toInt()
                    nb[i] = slotOf(newRows.before[nr], newRows.beforeExtrasAt(nr))
                    na[i] = slotOf(newRows.after[nr], newRows.afterExtrasAt(nr))
                }
                i++
            }
        }
        out += BlockEnds(world, shapes, size, cells, ob, oa, nb, na)
    }
    return Triple(out, seqs, skipped)
}

private fun tileEnds(tile: Tile, found: List<Rows>, skip: (Long, ActionKind) -> Boolean): TileEnds {
    val parts = inOrder(found)
    val total = parts.sumOf { it.size }
    val s = scratch.get()
    s.fit(total, total)
    val index = s.index
    val oldest = s.oldest
    val newest = s.newest
    val left = s.left
    val cellOf = s.cellOf
    val seams = LongArrayList()
    var kept = 0
    var skipped = 0
    for (p in parts.indices) {
        val rows = parts[p]
        for (r in 0 until rows.size) {
            val seq = rows.seq[r]
            if (skip(seq, ChronoKinds.action(rows.kind[r]))) {
                skipped++
                continue
            }
            s.seqs[kept++] = seq
            val ref = (p.toLong() shl 32) or r.toLong()
            val known = index.size
            val c = index.add(rows.cell[r])
            if (c == known) {
                oldest[c] = ref
                cellOf[c] = rows.cell[r]
            } else if (left[c] != rows.before[r]) {
                seams.add((c.toLong() shl 32) or left[c].toLong())
                seams.add(ref)
            }
            newest[c] = ref
            left[c] = rows.after[r]
        }
    }
    val n = index.size
    val keys = s.keys
    for (c in 0 until n) keys[c] = (cellOf[c].toLong() shl 32) or c.toLong()
    keys.sort(0, n)
    return TileEnds(
        tile, parts, keys.copyOf(n), oldest.copyOf(n), newest.copyOf(n), seams.toLongArray(),
        s.seqs.copyOf(kept), kept, skipped,
    )
}

private fun inOrder(found: List<Rows>): List<Rows> {
    if (found.size < 2) return found
    val parts = found.sortedBy { it.seq[0] }
    val apart = (1 until parts.size).all { parts[it - 1].seq[parts[it - 1].size - 1] < parts[it].seq[0] }
    return if (apart) parts else listOf(Rows.concat(parts).sorted())
}

private class TileEnds(
    val tile: Tile, val parts: List<Rows>, val cells: LongArray, val oldest: LongArray, val newest: LongArray,
    val seams: LongArray, val seqs: LongArray, val kept: Int, val skipped: Int,
) {
    inline fun breakRuns(follows: (after: Int, before: Int) -> Boolean) {
        for (i in seams.indices step 2) {
            val ref = seams[i + 1]
            val before = parts[(ref ushr 32).toInt()].before[ref.toInt()]
            if (!follows(seams[i].toInt(), before)) oldest[(seams[i] ushr 32).toInt()] = ref
        }
    }
}

private class Scratch {
    val index = IntIndex(4096)
    var oldest = LongArray(4096)
    var newest = LongArray(4096)
    var left = IntArray(4096)
    var cellOf = IntArray(4096)
    var keys = LongArray(4096)
    var seqs = LongArray(4096)

    fun fit(cells: Int, rows: Int) {
        if (cells > oldest.size) {
            oldest = LongArray(cells)
            newest = LongArray(cells)
            left = IntArray(cells)
            cellOf = IntArray(cells)
            keys = LongArray(cells)
        }
        if (rows > seqs.size) seqs = LongArray(rows)
        index.clear()
    }
}
