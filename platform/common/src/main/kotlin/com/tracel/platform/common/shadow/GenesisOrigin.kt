package com.tracel.platform.common.shadow

import com.tracel.annotations.Unstable
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.engine.rollback.origin.Origin
import com.tracel.engine.rollback.origin.OriginTile
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.rollback.world.LiveServer
import com.tracel.platform.common.shadow.origin.OriginSearch
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runInterruptible

/**
 * [OriginSearch] in the worlds whose past `Tracel` may look into.
 */
@Unstable
internal class GenesisOrigin(
    private val server: LiveServer,
    private val logging: (WorldId) -> LoggingSettings,
    private val search: OriginSearch,
) : Origin {
    override suspend fun changesIn(world: WorldId?, region: LookupRegion?): List<OriginTile> {
        val id = region?.world ?: world
        val worlds = if (id == null) server.worlds else listOfNotNull(server.world(id))
        val open = worlds.filter { world -> logging(world.id).let { it.blocks && it.predates } }
        val tracker = RollbackTracker.here() ?: RollbackTracker()
        return waiting { search.changesIn(open, region, tracker) }
    }
}

private val waiters = Together.WAITERS.executor.asCoroutineDispatcher()

/**
 * Runs [work] on a thread that may wait as long as it likes.
 */
internal suspend fun <T> waiting(work: () -> T): T = runInterruptible(waiters, work)
