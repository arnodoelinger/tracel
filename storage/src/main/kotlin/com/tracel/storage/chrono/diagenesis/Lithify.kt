package com.tracel.storage.chrono.diagenesis

import com.tracel.storage.StorageUnit
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.RowsBuilder
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.capsule.CapsuleView
import com.tracel.storage.chrono.capsule.LithCapsule
import com.tracel.storage.chrono.lith.Voids

/**
 * Silt into stratum, stratum into glacier, and glacier into permafrost, pressed on the way.
 */
internal class Lithify(
    private val filer: Filer,
    private val settings: DiagenesisSettings,
    private val windowMillis: Long,
    private val capsuleRows: Int,
    private val ledger: Ledger,
    private val tally: Tally,
) {
    /**
     * Gathers what is ripe in [tile] on [lane] at [now] and presses what is old,
     * or all of it with [pressAll]. [retired] worlds ripen and get old all at once.
     *
     * Says the bytes written.
     */
    fun run(unit: StorageUnit, tile: Tile, lane: Lane, now: Long, retired: Boolean, pressAll: Boolean): Long {
        val capsules = filer.capsules(unit, tile, lane)
        if (capsules.isEmpty()) return 0L
        val current = Math.floorDiv(now, windowMillis)
        val pinned = ledger.pinned(tile)
        fun isOld(held: Held) = retired || settings.isOld(held.view, current, windowMillis, capsuleRows)
        val groups = HashMap<Pair<Generation, Long>, MutableList<Held>>()
        val windowBytes = HashMap<Long, Long>()
        val ripe = ArrayList<Held>()
        for (held in capsules) windowBytes.merge(held.view.window, held.size, Long::plus)
        for (held in capsules) {
            val window = held.view.window
            if (window >= current && !retired) continue
            ripe += held
            if (isFull(held.view, capsuleRows)) continue
            val glacierAfter = if (windowBytes.getValue(window) < settings.dustBytes) 1 else settings.glacierAfterWindows
            val id = when {
                pinned -> Generation.STRATUM to window
                isOld(held) -> Generation.PERMAFROST to Math.floorDiv(window, settings.permafrostSpanWindows.toLong())
                current - lastOfSpan(window, settings.glacierSpanWindows) >= glacierAfter ->
                    Generation.GLACIER to Math.floorDiv(window, settings.glacierSpanWindows.toLong())
                else -> Generation.STRATUM to window
            }
            groups.getOrPut(id) { ArrayList() } += held
        }
        var written = 0L
        val merged = HashSet<Held>()
        for ([id, members] in groups) {
            if (members.size < 2) continue
            val rows = members.sumOf { it.rows }
            if ((rows + capsuleRows - 1) / capsuleRows >= members.size) continue
            val builder = RowsBuilder(maxOf(rows, 16))
            for (held in members) {
                val part = held.view.rows()
                for (r in 0 until part.size) builder.add(part, r)
                filer.forget(unit, tile, lane, held)
                merged += held
            }
            val window = members.minOf { it.view.window }
            var carried = Voids.NONE
            for (held in members) (held.view as? LithCapsule)?.let { carried += it.voids }
            val bytes = filer.lay(
                unit = unit,
                tile = tile,
                lane = lane,
                window = window,
                rows = builder.rows().sorted(),
                max = capsuleRows,
                cold = !pinned && (pressAll || id.first == Generation.PERMAFROST),
                carried = carried,
            )
            tally.wrote(id.first, bytes)
            written += bytes
        }
        if (!pinned) for (held in ripe) {
            if (held in merged || lane.isCold(held.view) || !(pressAll || isOld(held))) continue
            val bytes = filer.cool(unit, tile, lane, held)
            tally.wrote(Generation.STRATUM, bytes)
            written += bytes
        }
        return written
    }
}

/**
 * Whether [view] is due for pressing in window [current].
 *
 * A small capsule waits for its whole permafrost span, to be merged and pressed in one go.
 */
internal fun DiagenesisSettings.isOld(view: CapsuleView, current: Long, windowMillis: Long, capsuleRows: Int): Boolean {
    val last = if (isFull(view, capsuleRows)) Math.floorDiv(view.maxMillis, windowMillis)
    else lastOfSpan(view.window, permafrostSpanWindows)
    return current - last >= coldAfterWindows
}

private fun isFull(view: CapsuleView, capsuleRows: Int): Boolean = view.rowCount * 4 >= capsuleRows * 3

private fun lastOfSpan(window: Long, span: Int): Long = (Math.floorDiv(window, span.toLong()) + 1) * span - 1
