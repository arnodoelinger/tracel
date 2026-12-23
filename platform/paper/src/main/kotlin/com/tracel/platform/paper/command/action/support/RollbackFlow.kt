package com.tracel.platform.paper.command.action.support

import com.tracel.api.actor.Actor
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/**
 * Whose undo stack a job lands on: a player's own, or the console's.
 */
internal fun CommandSender.actor(): Actor.Player? = (this as? Player)?.let { Actor.Player(it.uniqueId) }
