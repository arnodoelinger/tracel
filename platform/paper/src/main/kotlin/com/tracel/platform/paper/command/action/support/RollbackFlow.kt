package com.tracel.platform.paper.command.action.support

import com.tracel.api.actor.Actor
import com.tracel.api.world.NamespacedName
import com.tracel.platform.paper.command.presenter.RollbackPresenter.mostly
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.paper.util.text.confirmHint
import com.tracel.platform.paper.util.text.needed
import com.tracel.platform.paper.util.text.tr
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/**
 * Whose undo stack a job lands on: a player's own, or the console's.
 */
internal fun CommandSender.actor(): Actor.Player? = (this as? Player)?.let { Actor.Player(it.uniqueId) }

/**
 * Asks [sender] to confirm when [blocks] or what [spawns] brings back is over its limit;
 * returns whether it asked.
 */
internal suspend fun TracelServices.askedToConfirm(
    sender: CommandSender,
    confirmed: Boolean,
    blocks: Int,
    spawns: suspend () -> Map<NamespacedName, Int>,
): Boolean {
    if (confirmed) return false
    val info = if (blocks > blockConfirmLimit) {
        tr("rollback.blocks", "count" to blocks, "limit" to blockConfirmLimit)
    } else {
        val found = spawns()
        val count = found.values.sum()
        if (count <= entityRestoreLimit) return false
        tr("rollback.entities", "count" to count, "mostly" to mostly(found), "limit" to entityRestoreLimit)
    }
    sender.needed(info = info, hint = confirmHint())
    return true
}
