package com.tracel.engine.rollback.structure.space

import com.tracel.model.world.BlockPos
import com.tracel.model.world.TILE_SHIFT
import com.tracel.model.world.WorldId
import com.tracel.model.world.packPair

/**
 * Splits [items] by the tile [at] puts each one in, in the order the tiles are first met. Items keep their order
 * inside a group. A tile is a chunk column, unless [shift] asks for bigger ones.
 *
 * A plan comes sorted by tile, so most items continue the group before them and cost no lookup; a map is only asked
 * when the tile changes. Grouping with a `Triple` of world and tile as the key allocated one per item.
 */
public fun <T> groupByTile(items: List<T>, shift: Int = TILE_SHIFT, at: (T) -> BlockPos): List<List<T>> {
    val groups = ArrayList<ArrayList<T>>()
    val byWorld = HashMap<WorldId, HashMap<Long, ArrayList<T>>>()
    var lastWorld: WorldId? = null
    var lastKey = 0L
    var last: ArrayList<T>? = null
    for (item in items) {
        (val world, val x, val z) = at(item)
        val key = packPair(x shr shift, z shr shift)
        val current = last
        if (current != null && key == lastKey && world == lastWorld) {
            current += item
            continue
        }
        val group = byWorld.getOrPut(world) { HashMap() }.getOrPut(key) { ArrayList<T>().also { groups += it } }
        group += item
        lastWorld = world
        lastKey = key
        last = group
    }
    return groups
}
