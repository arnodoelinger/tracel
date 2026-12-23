package com.tracel.storage.chrono.diagenesis

import com.tracel.storage.StorageUnit
import com.tracel.storage.chrono.Lane
import com.tracel.storage.chrono.RowsBuilder
import com.tracel.storage.chrono.Tile
import com.tracel.storage.chrono.capsule.CapsuleView
import com.tracel.storage.chrono.capsule.LithCapsule
import com.tracel.storage.chrono.lith.Voids

/**
 * Silt into stratum, stratum into glacier, glacier into permafrost.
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
        fun isOld(held: Held) =
            !pinned && (retired || pressAll || current - newestWindow(held.view, windowMillis) >= settings.coldAfterWindows)
        val groups = HashMap<Pair<Generation, Long>, MutableList<Held>>()
        val windowBytes = HashMap<Long, Long>()
        val ripe = ArrayList<Held>()
        for (held in capsules) windowBytes.merge(held.view.window, held.size, Long::plus)
        for (held in capsules) {
            val window = held.view.window
            if (window >= current && !retired) continue
            ripe += held
            if (held.rows * 4 >= capsuleRows * 3) continue
            fun ripe(span: Int, after: Int): Boolean =
                current - ((Math.floorDiv(window, span.toLong()) + 1) * span - 1) >= after
            val id = when {
                pinned -> Generation.STRATUM to window
                retired || ripe(settings.permafrostSpanWindows, settings.permafrostAfterWindows) ->
                    Generation.PERMAFROST to Math.floorDiv(window, settings.permafrostSpanWindows.toLong())
                ripe(settings.glacierSpanWindows, if (windowBytes.getValue(window) < settings.dustBytes) 1 else settings.glacierAfterWindows) ->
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
                cold = members.all(::isOld),
                carried = carried,
            )
            tally.wrote(id.first, bytes)
            written += bytes
        }
        for (held in ripe) {
            if (held in merged || lane.isCold(held.view) || !isOld(held)) continue
            val bytes = filer.cool(unit, tile, lane, held)
            tally.wrote(Generation.STRATUM, bytes)
            written += bytes
        }
        return written
    }
}

/**
 * The window of the last change in [view]: a merged capsule is filed under its first.
 */
internal fun newestWindow(view: CapsuleView, windowMillis: Long): Long = Math.floorDiv(view.maxMillis, windowMillis)
