package com.tracel.platform.paper.command.action.support

import com.tracel.api.rollback.RollbackPlan
import com.tracel.api.world.NamespacedName
import com.tracel.platform.paper.command.presenter.RollbackPresenter.mostly
import com.tracel.platform.paper.command.presenter.RollbackPresenter.stamp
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
     * The same for [plan], which is always asked about when it takes away what was there
     * before history.
     */
    fun askedToConfirm(sender: CommandSender, confirmed: Boolean, plan: RollbackPlan): Boolean {
        val beyond = plan.beyondHistory
        if (confirmed || beyond == null || beyond.blocks == 0) {
            return askedToConfirm(
                sender = sender,
                confirmed = confirmed,
                blocks = plan.blocks,
                spawns = { plan.entityTypes },
            )
        }
        sender.needed(
            info = tr("rollback.beyond.confirm", "date" to stamp(beyond.began)),
            hint = confirmHint(),
        )
        return true
    }

    /**
     * Asks [sender] to confirm when [blocks] or what [spawns] brings back is over its limit;
     * returns whether it asked.
     */
    fun askedToConfirm(
        sender: CommandSender,
        confirmed: Boolean,
        blocks: Int,
        spawns: () -> Map<NamespacedName, Int>,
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
