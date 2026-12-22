package com.tracel.engine.rollback.structure.group

import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.StructureStep

/**
 * What a group has written.
 */
public class WrittenSteps {
    private val tiles = ArrayList<List<StructureStep>>()
    private val loose = ArrayList<StructureStep>()
    private var tile: PackedBlocks? = null
    private var from = 0
    private var until = 0
    private var seenTiles = 0
    private var seenLoose = 0

    public operator fun plusAssign(step: StructureStep) {
        loose += step
    }

    public fun add(tile: PackedBlocks, from: Int, until: Int = from + 1) {
        if (tile !== this.tile || from != this.until) {
            close()
            this.tile = tile
            this.from = from
        }
        this.until = until
    }

    public fun all(): List<StructureStep> {
        close()
        return Joined.of(tiles + listOf(loose))
    }

    public fun fresh(): List<StructureStep> {
        close()
        val new = tiles.subList(seenTiles, tiles.size) + listOf(loose.subList(seenLoose, loose.size))
        seenTiles = tiles.size
        seenLoose = loose.size
        return Joined.of(new)
    }

    private fun close() {
        tile?.let { tiles += it.subList(from, until) }
        tile = null
    }
}
