package com.tracel.platform.paper.command.action

import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.paper.util.text.send
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import java.util.concurrent.atomic.AtomicBoolean

/**
 * `/tracel developer stop` and `start`: history closes and opens again.
 */
class DeveloperSwitch(private val plugin: TracelPlugin) {
    private val busy = AtomicBoolean(false)

    /**
     * Closes history the way a shutdown would, minus the shutdown.
     */
    fun stop(sender: CommandSender) = flip(sender, "developer.stopping", "developer.stopped") { plugin.halt() }

    /**
     * Opens it again, as if the server had just started.
     */
    fun start(sender: CommandSender) = flip(sender, "developer.starting", "developer.started") { plugin.resume() }

    private fun flip(sender: CommandSender, before: String, after: String, work: () -> Unit) {
        if (!busy.compareAndSet(false, true)) {
            sender.send("developer.busy")
            return
        }
        sender.send(before)
        Bukkit.getGlobalRegionScheduler().execute(plugin) {
            try {
                work()
                sender.send(after)
            } catch (failure: Throwable) {
                sender.send("developer.failed", "reason" to failure.messageOrName())
            } finally {
                busy.set(false)
                for (player in Bukkit.getOnlinePlayers()) player.scheduler.run(plugin, { player.updateCommands() }, null)
            }
        }
    }
}
