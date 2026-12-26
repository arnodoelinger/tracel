package com.tracel.platform.paper.services

import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.scheduler.TracelSchedulers
import kotlinx.coroutines.CoroutineDispatcher
import org.bukkit.Bukkit
import org.bukkit.plugin.Plugin
import java.util.*

/**
 * [TracelSchedulers] backed by `Paper`'s `Folia`-safe schedulers.
 */
class TracelSchedulers(
    private val plugin: Plugin,
    override val storage: CoroutineDispatcher,
) : TracelSchedulers {
    override val global: CoroutineDispatcher = GlobalDispatcher(plugin)

    override val async: CoroutineDispatcher = AsyncDispatcher(plugin)

    override fun region(location: HolderId.Block): CoroutineDispatcher = RegionDispatcher(plugin, location)

    override fun entity(entity: UUID): CoroutineDispatcher = EntityDispatcher(plugin, entity)

    /**
     * Runs [work] on the thread of [player], [ticks] on, if they are still here.
     */
    fun onPlayer(player: UUID, ticks: Long, work: () -> Unit) {
        val online = Bukkit.getPlayer(player) ?: return
        online.scheduler.runDelayed(plugin, { work() }, null, ticks)
    }
}
