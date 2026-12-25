package com.tracel.platform.paper.bukkit.shadow

import com.tracel.annotations.Unstable
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.rollback.origin.Origin
import com.tracel.engine.rollback.origin.OriginTile
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.paper.bukkit.shadow.origin.OriginSearch
import com.tracel.platform.paper.bukkit.world.at
import org.bukkit.Bukkit
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runInterruptible

/**
 * [OriginSearch] in the worlds whose past `Tracel` may look into.
 */
@Unstable
internal class GenesisOrigin(private val logging: LoggingSettings, private val search: OriginSearch) : Origin {
    override suspend fun changesIn(world: WorldId?, region: LookupRegion?): List<OriginTile> {
        val id = region?.world ?: world
        val worlds = if (id == null) Bukkit.getWorlds() else listOfNotNull(Bukkit.getWorld(id.uuid))
        val open = worlds.filter { of -> logging.at(of).let { it.blocks && it.predates } }
        return waiting { search.changesIn(open, region) }
    }
}

private val waiters = Together.WAITERS.executor.asCoroutineDispatcher()

/**
 * Runs [work] on a thread that may wait as long as it likes.
 */
internal suspend fun <T> waiting(work: () -> T): T = runInterruptible(waiters, work)
