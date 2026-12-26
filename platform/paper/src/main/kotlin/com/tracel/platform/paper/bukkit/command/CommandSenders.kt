package com.tracel.platform.paper.bukkit.command

import com.tracel.platform.common.capture.blame.CommandRun
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import org.bukkit.command.BlockCommandSender
import org.bukkit.command.CommandSender
import org.bukkit.entity.Entity
import org.bukkit.entity.Player

/**
 * A command run by this sender.
 */
internal fun CommandSender.commandRun(): CommandRun = when (this) {
    is Player -> CommandRun.byPlayer(uniqueId)
    is BlockCommandSender -> CommandRun.byBlock(block.toBlockPos())
    is Entity -> CommandRun.byEntity(uniqueId)
    else -> CommandRun.byNobody()
}
