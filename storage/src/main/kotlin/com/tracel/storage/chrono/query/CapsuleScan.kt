package com.tracel.storage.chrono.query

import com.tracel.engine.model.world.Box
import com.tracel.storage.chrono.Cell
import com.tracel.storage.chrono.Rows
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.capsule.Capsule

/**
 * The sieve, applied to one piece.
 */
internal object CapsuleScan {
    /**
     * One bit per palette entry; [all] when every one is set and the column need not be read at all.
     */
    class Mask(val bits: LongArray, val all: Boolean)

    /**
     * Rows of a sealed capsule the sieve lets through, ascending; the state test is left to materializing.
     */
    class Admitted(val at: IntArray, val size: Int, val stateBits: LongArray?)

    /**
     * The rows of [piece] in [tile] that [sieve] lets through, or `null` for none.
     */
    fun select(piece: Piece, tile: Tile, sieve: Sieve): Rows? {
        if (piece.maxMillis < sieve.since || piece.minMillis > sieve.until) return null
        piece.blocks?.let { return selectSealed(it, tile, sieve) }

        // Other lanes have no column layout to scan; their palettes still rule a capsule out on the header alone
        val capsule = piece.capsule
        if (maskOf(capsule.actors, sieve.actors) == null || maskOf(capsule.kinds, sieve.kinds) == null) return null
        return selectRows(piece.rows(), tile, sieve)
    }

    /**
     * The same questions, asked of plain rows one by one: live pieces are small and recent.
     */
    fun selectRows(rows: Rows, tile: Tile, sieve: Sieve): Rows? {
        val box = sieve.box
        val wholeBox = box.coversColumns(tile)
        val states = sieve.states
        var selection: IntArray? = null
        var kept = 0
        for (i in 0 until rows.size) {
            val ok = sieve.admitsTime(rows.millis[i]) &&
                    sieve.actors.admits(rows.actor[i]) &&
                    sieve.kinds.admits(rows.kind[i]) &&
                    (wholeBox || box.contains(tile, Cell(rows.cell[i]))) &&
                    (states == null || states.admits(rows.before[i]) || states.admits(rows.after[i]))
            if (ok) {
                selection?.set(kept, i)
                kept++
            } else if (selection == null) {
                selection = IntArray(rows.size)
                for (k in 0 until kept) selection[k] = k
            }
        }
        return when {
            kept == 0 -> null
            selection == null -> rows
            else -> rows.pick(selection, kept)
        }
    }

    /**
     * A palette, turned into one bit per entry by [test]; `null` when no entry passes.
     */
    @Suppress("NOTHING_TO_INLINE")
    inline fun maskOf(palette: IntArray, test: IdTest): Mask? {
        if (palette.isEmpty()) return null
        val bits = LongArray((palette.size + 63) ushr 6)
        var admitted = 0
        for (i in palette.indices) {
            if (!test.admits(palette[i])) continue
            bits[i ushr 6] = bits[i ushr 6] or (1L shl i)
            admitted++
        }
        if (admitted == 0) return null
        return Mask(bits, admitted == palette.size)
    }

    /**
     * Which rows of [capsule] in [tile] the sieve lets through, by index, with [millis] its time column.
     */
    fun admitted(capsule: Capsule, tile: Tile, sieve: Sieve, millis: LongArray): Admitted? {
        if (capsule.maxMillis < sieve.since || capsule.minMillis > sieve.until) return null
        val actorMask = maskOf(capsule.actors, sieve.actors) ?: return null
        val kindMask = maskOf(capsule.kinds, sieve.kinds) ?: return null
        val stateMask = sieve.states?.let { maskOf(capsule.states, it) ?: return null }
        val cellMask = if (sieve.box.coversColumns(tile)) null else cellMaskOf(capsule, tile, sieve.box) ?: return null
        val n = capsule.rowCount
        if (n == 0) return null
        val actorIdx = if (actorMask.all) null else capsule.actorIndexes()
        val kindIdx = if (kindMask.all) null else capsule.kindIndexes()
        val cellIdx = if (cellMask == null) null else capsule.cellIndexes()
        val at = IntArray(n)
        var kept = 0
        for (i in 0 until n) {
            at[kept] = i
            val ok = sieve.admitsTime(millis[i]) &&
                    (actorIdx == null || bit(actorMask.bits, actorIdx[i])) &&
                    (kindIdx == null || bit(kindMask.bits, kindIdx[i])) &&
                    (cellIdx == null || bit(cellMask!!, cellIdx[i]))
            kept += if (ok) 1 else 0
        }
        if (kept == 0) return null
        return Admitted(
            if (kept * 2 < n) at.copyOf(kept) else at,
            kept,
            if (stateMask == null || stateMask.all) null else stateMask.bits,
        )
    }

    private fun selectSealed(capsule: Capsule, tile: Tile, sieve: Sieve): Rows? {
        val actorMask = maskOf(capsule.actors, sieve.actors) ?: return null
        val kindMask = maskOf(capsule.kinds, sieve.kinds) ?: return null
        val stateMask = sieve.states?.let { maskOf(capsule.states, it) ?: return null }
        val cellMask = if (sieve.box.coversColumns(tile)) null else cellMaskOf(capsule, tile, sieve.box) ?: return null

        val n = capsule.rowCount
        if (n == 0) return null

        val hasActorFilter = !actorMask.all
        val hasKindFilter = !kindMask.all
        val hasCellFilter = cellMask != null
        val needSelection = hasActorFilter || hasKindFilter || hasCellFilter

        val actorIdx = if (hasActorFilter) capsule.actorIndexes() else null
        val kindIdx = if (hasKindFilter) capsule.kindIndexes() else null
        val cellIdx = if (hasCellFilter) capsule.cellIndexes() else null
        val activeCellMask: LongArray? = cellMask

        val selection = if (needSelection) IntArray(n) else null
        var kept = -1

        if (needSelection && selection != null) {
            kept = 0
            for (i in 0 until n) {
                val ok = (actorIdx == null || bit(actorMask.bits, actorIdx[i])) &&
                        (kindIdx == null || bit(kindMask.bits, kindIdx[i])) &&
                        (cellIdx == null || activeCellMask == null || bit(activeCellMask, cellIdx[i]))
                if (ok) {
                    selection[kept] = i
                    kept++
                }
            }
            if (kept == 0) return null
        }

        val wholeTime = capsule.minMillis >= sieve.since && capsule.maxMillis <= sieve.until
        val millis = if (wholeTime) null else capsule.millis()
        if (millis != null) {
            if (kept < 0) {
                val sel = selection ?: IntArray(n)
                var out = 0
                for (i in 0 until n) {
                    if (sieve.admitsTime(millis[i])) {
                        sel[out] = i
                        out++
                    }
                }
                if (out == 0) return null
                kept = out
                return capsule.materialize(
                    selection = if (kept == n) null else sel,
                    kept = kept,
                    cellIdx = cellIdx,
                    actorIdx = actorIdx,
                    kindIdx = kindIdx,
                    millis = millis,
                    stateBits = if (stateMask == null || stateMask.all) null else stateMask.bits,
                )
            } else {
                val sel = selection!!
                var out = 0
                for (j in 0 until kept) {
                    val i = sel[j]
                    if (sieve.admitsTime(millis[i])) {
                        sel[out] = i
                        out++
                    }
                }
                kept = out
                if (kept == 0) return null
            }
        }

        val every = kept < 0 || kept == n
        return capsule.materialize(
            selection = if (every) null else selection,
            kept = if (every) n else kept,
            cellIdx = cellIdx,
            actorIdx = actorIdx,
            kindIdx = kindIdx,
            millis = millis,
            stateBits = if (stateMask == null || stateMask.all) null else stateMask.bits,
        )
    }

    @Suppress("NOTHING_TO_INLINE")
    private inline fun bit(mask: LongArray, i: Int): Boolean = (mask[i ushr 6] ushr i) and 1L != 0L

    private fun cellMaskOf(capsule: Capsule, tile: Tile, box: Box): LongArray? {
        val cells = capsule.cells
        val bits = LongArray((cells.size + 63) ushr 6)
        val minX = (box.minX.toLong() - tile.originX).coerceIn(0L, 16L).toInt()
        val maxX = (box.maxX.toLong() - tile.originX).coerceIn(-1L, 15L).toInt()
        val minZ = (box.minZ.toLong() - tile.originZ).coerceIn(0L, 16L).toInt()
        val maxZ = (box.maxZ.toLong() - tile.originZ).coerceIn(-1L, 15L).toInt()
        val minY = box.minY
        val maxY = box.maxY
        var admitted = 0
        for (i in cells.indices) {
            val cell = cells[i]
            val x = cell and 15
            val z = (cell ushr 4) and 15
            val y = cell shr 8
            if (x !in minX..maxX || z < minZ || z > maxZ || y < minY || y > maxY) continue
            bits[i ushr 6] = bits[i ushr 6] or (1L shl i)
            admitted++
        }
        return if (admitted == 0) null else bits
    }
}
