package com.tracel.engine.rollback.structure.group

import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep

/**
 * What a group has written.
 */
public class WrittenSteps {
    private val written = Stretches()
    private val untold = Stretches()
    private val loose = ArrayList<StructureStep>()
    private var seenLoose = 0

    public operator fun plusAssign(step: StructureStep) {
        loose += step
    }

    /**
     * Blocks [from] to [until] of [tile]. The ones already [told] do not come back in [fresh].
     */
    public fun add(tile: PackedBlocks, from: Int, until: Int = from + 1, told: Boolean = false) {
        written.add(tile, from, until)
        if (!told) untold.add(tile, from, until)
    }

    public fun all(): List<StructureStep> = Joined.of(written.closed() + listOf(loose))

    /**
     * What nobody was told of since the last call.
     */
    public fun fresh(): List<StructureStep> {
        val new = Joined.of(untold.closed() + listOf(loose.subList(seenLoose, loose.size)))
        untold.clear()
        seenLoose = loose.size
        return new
    }
}

/**
 * Pieces of tiles, those that follow each other as one.
 */
private class Stretches {
    private var parts = ArrayList<List<StructureStep>>()
    private var tile: PackedBlocks? = null
    private var from = 0
    private var until = 0

    fun add(tile: PackedBlocks, from: Int, until: Int) {
        if (tile !== this.tile || from != this.until) {
            close()
            this.tile = tile
            this.from = from
        }
        this.until = until
    }

    fun closed(): List<List<StructureStep>> {
        close()
        return parts
    }

    fun clear() {
        parts = ArrayList()
    }

    private fun close() {
        tile?.let { parts += it.subList(from, until) }
        tile = null
    }
}
