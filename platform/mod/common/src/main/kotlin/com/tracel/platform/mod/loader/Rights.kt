package com.tracel.platform.mod.loader

import com.tracel.platform.common.command.tree.Permission
import net.minecraft.server.level.ServerPlayer

/**
 * As on `Paper`: an operator of any level may do everything. Whoever is no [player] is the console,
 * a command block or a function, and needs a [trusted] source.
 */
fun mayByDefault(permission: Permission, player: ServerPlayer?, trusted: () -> Boolean): Boolean = when {
    permission.free -> true
    player == null -> trusted()
    else -> player.level().server.playerList.isOp(player.nameAndId())
}
