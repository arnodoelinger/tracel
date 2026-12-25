package com.tracel.platform.paper.bukkit.world

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.util.geometry.Place
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import java.util.*

/**
 * The live world for [id], or `null` if it is not loaded.
 */
fun worldOf(id: WorldId): World? = Bukkit.getWorld(id.uuid)

/**
 * The live world for [uuid], or `null` if it is not loaded.
 */
fun worldOf(uuid: UUID): World? = Bukkit.getWorld(uuid)

/**
 * The live player, or `null` if they are offline.
 */
fun playerOf(uuid: UUID): Player? = Bukkit.getPlayer(uuid)

/**
 * @return `true` if this thread owns the chunk at these block coordinates.
 */
internal fun ownsChunkAt(world: World, blockX: Int, blockZ: Int): Boolean =
    runCatching { Bukkit.isOwnedByCurrentRegion(world, blockX shr 4, blockZ shr 4) }.getOrDefault(false)

/**
 * @return `true` if this thread owns the chunk [at] is in.
 *
 * Missing world is not owned.
 */
internal fun ownsChunkAt(at: BlockPos): Boolean {
    val world = Bukkit.getWorld(at.world.uuid) ?: return false
    return ownsChunkAt(world, at.x, at.z)
}

/**
 * This very point.
 */
internal fun Location.toPlace(): Place? {
    val world = world ?: return null
    return Place(WorldId(world.uid), x, y, z)
}

/**
 * This point as `Bukkit` has it, or `null` if the world is not loaded.
 */
internal fun Place.toLocation(): Location? {
    val world = Bukkit.getWorld(world.uuid) ?: return null
    return Location(world, x, y, z)
}
