package com.tracel.platform.paper.command.action.support

import com.tracel.api.world.NamespacedName
import com.tracel.platform.paper.command.presenter.RollbackPresenter.mostly
import com.tracel.platform.paper.util.text.confirmHint
import com.tracel.platform.paper.util.text.needed
import com.tracel.platform.paper.util.text.tr
import org.bukkit.command.CommandSender

/**
 * How much a rollback may bring back before whoever asked has to say yes.
 *
 * [entities] is the only one that changes while the server runs, from the setup.
 */
internal class RollbackLimits(@Volatile var entities: Int, private val blocks: Int) {
    /**
     * Asks [sender] to confirm when [blocks] or what [spawns] brings back is over its limit;
     * returns whether it asked.
     */
    suspend fun askedToConfirm(
        sender: CommandSender,
        confirmed: Boolean,
        blocks: Int,
        spawns: suspend () -> Map<NamespacedName, Int>,
    ): Boolean {
        if (confirmed) return false
        val info = if (blocks > this.blocks) {
            tr("rollback.blocks", "count" to blocks, "limit" to this.blocks)
        } else {
            val found = spawns()
            val count = found.values.sum()
            if (count <= entities) return false
            tr("rollback.entities", "count" to count, "mostly" to mostly(found), "limit" to entities)
        }
        sender.needed(info = info, hint = confirmHint())
        return true
    }
}
