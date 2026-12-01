package com.tracel.plugin.bukkit.shadow

import com.tracel.api.world.LookupArea
import kotlin.math.abs

/** The chunks a lookup area covers, as chunk keys, nearest its middle first; a whole world is none. */
internal object AreaChunks {
    fun of(area: LookupArea, limit: Int): List<Long> {
        val [minX, minZ, maxX, maxZ] = when (area) {
            is LookupArea.Around -> listOf(
                (area.center.x - area.radius) shr 4, (area.center.z - area.radius) shr 4,
                (area.center.x + area.radius) shr 4, (area.center.z + area.radius) shr 4,
            )
            is LookupArea.Cube -> listOf(area.minX shr 4, area.minZ shr 4, area.maxX shr 4, area.maxZ shr 4)
            is LookupArea.Chunks -> listOf(
                (area.center.x shr 4) - area.radius, (area.center.z shr 4) - area.radius,
                (area.center.x shr 4) + area.radius, (area.center.z shr 4) + area.radius,
            )
            is LookupArea.World -> return emptyList()
        }
        val midX = (minX + maxX) / 2
        val midZ = (minZ + maxZ) / 2
        val keys = ArrayList<Long>()
        for (x in minX..maxX) for (z in minZ..maxZ) keys += key(x, z)
        return keys.sortedBy { maxOf(abs(xOf(it) - midX), abs(zOf(it) - midZ)) }.take(limit)
    }

    fun key(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    fun xOf(key: Long): Int = (key shr 32).toInt()

    fun zOf(key: Long): Int = key.toInt()
}
