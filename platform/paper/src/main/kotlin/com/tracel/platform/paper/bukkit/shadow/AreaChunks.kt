package com.tracel.platform.paper.bukkit.shadow

import com.tracel.api.world.LookupArea

/**
 * The chunks a lookup area covers, as chunk keys, nearest its middle first; a whole world is none.
 */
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
            is LookupArea.World, LookupArea.Server -> return emptyList()
        }
        val midX = (minX + maxX) / 2
        val midZ = (minZ + maxZ) / 2
        val keys = ArrayList<Long>()
        if (limit <= 0) return keys
        val reach = maxOf(midX - minX, maxX - midX, midZ - minZ, maxZ - midZ)
        for (r in 0..reach) {
            val x0 = maxOf(minX, midX - r)
            val x1 = minOf(maxX, midX + r)
            for (z in intArrayOf(midZ - r, midZ + r).distinct()) {
                if (z !in minZ..maxZ) continue
                for (x in x0..x1) {
                    keys += key(x, z)
                    if (keys.size >= limit) return keys
                }
            }
            val z0 = maxOf(minZ, midZ - r + 1)
            val z1 = minOf(maxZ, midZ + r - 1)
            for (x in intArrayOf(midX - r, midX + r).distinct()) {
                if (x !in minX..maxX) continue
                for (z in z0..z1) {
                    keys += key(x, z)
                    if (keys.size >= limit) return keys
                }
            }
        }
        return keys
    }

    fun key(x: Int, z: Int): Long = (x.toLong() shl 32) or (z.toLong() and 0xFFFFFFFFL)

    fun xOf(key: Long): Int = (key shr 32).toInt()

    fun zOf(key: Long): Int = key.toInt()
}
