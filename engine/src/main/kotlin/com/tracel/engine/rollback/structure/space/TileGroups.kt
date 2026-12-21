package com.tracel.engine.rollback.structure.space

import com.tracel.model.rollback.Joined
import com.tracel.model.world.BlockPos
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.WorldId
import com.tracel.model.world.packPair

/**
 * Splits [items] by the tile [at] puts each one in, in the order the tiles are first met. Items keep their order
 * inside a group. A tile is a chunk column, unless [shift] asks for bigger ones.
 *
 * A plan comes sorted by tile, so a group is mostly one stretch of [items], and a stretch is a view.
 */
public fun <T> groupByTile(items: List<T>, shift: Int = TILE_SHIFT, at: (T) -> BlockPos): List<List<T>> {
    val groups = ArrayList<ArrayList<List<T>>>()
    val byWorld = HashMap<WorldId, HashMap<Long, ArrayList<List<T>>>>()
    var from = 0
    var last: ArrayList<List<T>>? = null
    var lastWorld: WorldId? = null
    var lastKey = 0L
    items.forEachIndexed { i, item ->
        (val world, val x, val z) = at(item)
        val key = packPair(x shr shift, z shr shift)
        if (last != null && key == lastKey && world == lastWorld) return@forEachIndexed
        last?.add(items.subList(from, i))
        from = i
        last = byWorld.getOrPut(world) { HashMap() }.getOrPut(key) { ArrayList<List<T>>(1).also { groups += it } }
        lastWorld = world
        lastKey = key
    }
    last?.add(items.subList(from, items.size))
    return groups.map { Joined.of(it) }
}
