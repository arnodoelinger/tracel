package com.tracel.engine.rollback.structure.plan

import com.tracel.engine.model.log.SeqSet

private const val NOWHERE = Int.MIN_VALUE
private const val SECTIONS = 256
private const val BOTTOM = SECTIONS / 2

/**
 * What planning one tile needs, handed on to the next one.
 */
internal class TileScratch(private val whole: Boolean) {
    private val byHeight = arrayOfNulls<PlanSection>(SECTIONS)
    private val spare = ArrayList<PlanSection>()
    private var cells = IntArray(256)
    private var targets = IntArray(256)
    private var expecteds = IntArray(256)
    private var places = LongArray(64)
    private var words = LongArray(64)
    private var taken = 0
    private var worldSeqs = LongArray(16)
    private var worldCells = IntArray(16)
    private var remembered = 0

    val clearedY = IntArray(256) { NOWHERE }
    val clearedSince = LongArray(256)

    fun section(cell: Int): PlanSection {
        val height = (cell shr 12) + BOTTOM
        return byHeight[height] ?: (spare.removeLastOrNull() ?: PlanSection(whole)).also { byHeight[height] = it }
    }

    inline fun eachCellDown(visit: (PlanSection, Int) -> Unit) {
        for (height in SECTIONS - 1 downTo 0) {
            val section = byHeight[height] ?: continue
            for (w in 63 downTo 0) {
                var left = section.seen.words[w]
                while (left != 0L) {
                    val bit = 63 - left.countLeadingZeroBits()
                    left = left xor (1L shl bit)
                    visit(section, (height - BOTTOM shl 12) or (w shl 6) or bit)
                }
            }
        }
    }

    fun take(seq: Long) {
        val place = seq ushr 6
        if (taken == 0 || places[taken - 1] != place) {
            if (taken == places.size) {
                places = places.copyOf(taken * 2)
                words = words.copyOf(taken * 2)
            }
            places[taken] = place
            words[taken++] = 0L
        }
        words[taken - 1] = words[taken - 1] or (1L shl seq.toInt())
    }

    fun remember(seq: Long, cell: Int) {
        if (remembered == worldSeqs.size) {
            worldSeqs = worldSeqs.copyOf(remembered * 2)
            worldCells = worldCells.copyOf(remembered * 2)
        }
        worldSeqs[remembered] = seq
        worldCells[remembered++] = cell
    }

    fun takenInto(all: SeqSet) {
        for (t in 0 until taken) all.add(places[t], words[t])
        for (r in 0 until remembered) {
            val cell = worldCells[r]
            val section = section(cell)
            if (!section.walked.has(cell)) continue
            val q = (cell and CELL_MASK) * PlanSection.SEQS
            if (worldSeqs[r] in section.seqs[q + CHAIN_FIRST]..section.seqs[q + CHAIN_LAST]) all += worldSeqs[r]
        }
    }

    fun step(index: Int, cell: Int, target: Int, expected: Int) {
        if (index == cells.size) {
            cells = cells.copyOf(index * 2)
            targets = targets.copyOf(index * 2)
            expecteds = expecteds.copyOf(index * 2)
        }
        cells[index] = cell
        targets[index] = target
        expecteds[index] = expected
    }

    fun cell(step: Int): Int = cells[step]

    fun target(step: Int): Int = targets[step]

    fun expected(step: Int): Int = expecteds[step]

    fun clear() {
        for (height in byHeight.indices) {
            val section = byHeight[height] ?: continue
            section.seen.words.fill(0L)
            section.picked.words.fill(0L)
            section.walked.words.fill(0L)
            byHeight[height] = null
            spare += section
        }
        if (whole) clearedY.fill(NOWHERE)
        taken = 0
        remembered = 0
    }
}
