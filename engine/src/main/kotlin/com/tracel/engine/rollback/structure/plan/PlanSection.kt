package com.tracel.engine.rollback.structure.plan


internal const val CELL_MASK = 4095

// What a cell of PlanSection.cells holds, all of it places in the tile's shapes
internal const val TARGET = 0
internal const val EXPECTED = 1
internal const val LAST_BEFORE = 2
internal const val FIRST_AFTER = 3

// PlanSection.chains
internal const val LATEST_BEFORE = 0
internal const val LATEST_AFTER = 1
internal const val LINK = 2
internal const val RUN_TARGET = 3
internal const val CHAIN_TARGET = 4
internal const val CHAIN_EXPECTED = 5

// PlanSection.seqs
internal const val LATEST = 0
internal const val RUN_FIRST = 1
internal const val CHAIN_FIRST = 2
internal const val CHAIN_LAST = 3

// Latest change
internal const val BY_PICK = 1
internal const val BY_NOBODY = 2
internal const val LINKS = BY_PICK or BY_NOBODY
internal const val OPEN = 4

internal const val NONE = -1

/**
 * A bit for every cell of a section.
 */
@JvmInline
internal value class CellBits(val words: LongArray = LongArray(64)) {
    fun has(cell: Int): Boolean = words[cell and CELL_MASK ushr 6] and (1L shl cell) != 0L

    fun set(cell: Int) {
        val w = cell and CELL_MASK ushr 6
        words[w] = words[w] or (1L shl cell)
    }
}

/**
 * How far the plan of 16 x 16 x 16 cells has come.
 *
 * Only what [seen] and [picked] name means anything.
 */
internal class PlanSection(whole: Boolean) {
    val seen = CellBits()
    val picked = CellBits()
    val walked = CellBits()
    val cells = IntArray(4096 * CELL)
    val chains = IntArray(if (whole) 4096 * CHAIN else 0)
    val seqs = LongArray(if (whole) 4096 * SEQS else 0)

    companion {
        const val CELL = 4
        const val CHAIN = 6
        const val SEQS = 4
    }
}
