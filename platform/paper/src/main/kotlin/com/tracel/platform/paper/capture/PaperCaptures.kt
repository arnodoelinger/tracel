package com.tracel.platform.paper.capture

import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.server.Ticks
import kotlinx.coroutines.CoroutineScope
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.plugin.Plugin

/**
 * [PendingCaptures] that wait for places and entities of `Bukkit`.
 */
class PaperCaptures(
    private val plugin: Plugin,
    ticks: Ticks,
    scope: CoroutineScope,
    unit: UnitOfWork,
) : PendingCaptures(ticks, scope, unit) {
    /**
     * Runs [work] on the region that owns [at]; a flush waits for it.
     */
    fun later(at: Location, ticks: Long = 1L, work: () -> Unit) =
        later(WorldId(at.world.uid), at.blockX shr 4, at.blockZ shr 4, ticks, work)

    /**
     * Runs [work] on the scheduler of [entity].
     */
    fun later(entity: Entity, ticks: Long = 1L, gone: () -> Unit = {}, work: () -> Unit) {
        val owed = owe()
        val scheduled = entity.scheduler.runDelayed(plugin, { owed.run(work) }, { gone(); owed.release() }, ticks)
        if (scheduled == null) {
            gone()
            owed.release()
        }
    }
}
