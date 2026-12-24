package com.tracel.engine.rollback.structure

import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.parts
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.packPair

/**
 * Splits [items] by the tile [at] puts each one in, in the order the tiles are first met.
 * Items keep their order inside a group. A tile is a chunk column.
 *
 * A plan comes sorted by tile, so a group is mostly one stretch of [items], and a stretch
 * is a view.
 */
public fun <T> groupByTile(items: List<T>, at: (T) -> BlockPos): List<List<T>> {
    val groups = ArrayList<ArrayList<List<T>>>()
    val byWorld = HashMap<WorldId, HashMap<Long, ArrayList<List<T>>>>()
    for (part in items.parts()) {
        var from = 0
        var last: ArrayList<List<T>>? = null
        var lastWorld: WorldId? = null
        var lastKey = 0L
        for (i in part.indices) {
            (val world, val x, val z) = at(part[i])
            val key = packPair(x shr TILE_SHIFT, z shr TILE_SHIFT)
            if (last != null && key == lastKey && world == lastWorld) continue
            last?.add(part.subList(from, i))
            from = i
            last = byWorld.getOrPut(world) { HashMap() }.getOrPut(key) { ArrayList<List<T>>(1).also { groups += it } }
            lastWorld = world
            lastKey = key
            if (part is PackedBlocks) break
        }
        last?.add(if (from == 0) part else part.subList(from, part.size))
    }
    return groups.map { Joined.of(it) }
}
