package com.tracel.platform.paper.integration.worldguard

import com.tracel.api.world.BlockPlace
import com.tracel.api.world.LookupArea
import com.tracel.engine.common.io.failed
import com.tracel.platform.common.command.tree.Region
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.entity.Player
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger

private val logger = Logger.getLogger("com.tracel.Regions")

/**
 * A `WorldGuard` region as a box in [world].
 *
 * Only cuboid regions fill their box; the box of any other shape holds blocks outside the region.
 */
internal class RegionBox(
    override val id: String,
    override val world: UUID,
    min: BlockPlace,
    max: BlockPlace,
    cuboid: Boolean,
    whole: Boolean,
) : Region {
    override val area: LookupArea = if (whole) LookupArea.World(world) else LookupArea.Cube(min, max)
    override val exact: Boolean = cuboid || whole
}

/**
 * Looks regions up when `WorldGuard` is on the server.
 */
internal object Regions {
    private const val PLUGIN = "WorldGuard"

    val available: Boolean get() = Bukkit.getPluginManager().isPluginEnabled(PLUGIN)

    /**
     * The region called [name], in [prefer] if it has one, else in the first world that does.
     */
    fun find(name: String, prefer: World?): RegionBox? = guarded {
        val worlds = listOfNotNull(prefer) + Bukkit.getWorlds().filter { it != prefer }
        worlds.firstNotNullOfOrNull { WorldGuardRegions.find(it, name) }
    }

    /**
     * IDs of regions in [player]'s world that contain [typed], the nearest to the player first,
     * at most [limit].
     */
    fun nearby(player: Player, typed: String, limit: Int): List<String> =
        guarded { WorldGuardRegions.nearby(player, typed, limit) } ?: emptyList()

    private inline fun <T> guarded(read: () -> T): T? {
        if (!available) return null
        return try {
            read()
        } catch (failure: Throwable) {
            logger.failed("WorldGuard regions could not be read", failure, level = Level.FINE)
            null
        }
    }
}
