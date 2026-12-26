package com.tracel.platform.paper.features.developer

import com.tracel.engine.store.admin.StoreWorkbench
import com.tracel.platform.common.command.developer.DeveloperBench
import com.tracel.platform.common.command.developer.DeveloperDesk
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.paper.TracelPlugin
import org.bukkit.Bukkit

/**
 * [DeveloperDesk] over [plugin]. There is no [bench] while it is stopped.
 */
internal class PluginDesk(private val plugin: TracelPlugin, private val bench: DeveloperBench?) : DeveloperDesk {
    override val running: Boolean get() = bench != null

    override fun settle(caller: Caller, done: String, work: suspend StoreWorkbench.() -> Unit) {
        bench?.run(caller, done, work)
    }

    override fun switch(on: Boolean, done: (Throwable?) -> Unit) = Bukkit.getGlobalRegionScheduler().execute(plugin) {
        val failure = try {
            if (on) plugin.resume() else plugin.halt()
            null
        } catch (failure: Throwable) {
            failure
        }
        done(failure)
        for (player in Bukkit.getOnlinePlayers()) player.scheduler.run(plugin, { player.updateCommands() }, null)
    }
}
