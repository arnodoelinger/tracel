package com.tracel.platform.fabric.command

import com.tracel.platform.common.command.tree.Permission
import net.fabricmc.fabric.api.permission.v1.PermissionContext
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.permissions.PermissionLevel

/**
 * Whether they have the right to [permission]: a permission mod decides,
 * or else it is as on `Paper`, where an operator of any level may do everything.
 */
internal fun PermissionContext.may(permission: Permission): Boolean {
    val [namespace, path] = permission.node.split('.', limit = 2)
    return checkPermission(Identifier.fromNamespaceAndPath(namespace, path), permission.free || isOperator)
}

// Without a player it is the console, a command block or a function
private val PermissionContext.isOperator: Boolean
    get() {
        val player = get(PermissionContext.ENTITY) as? ServerPlayer
            ?: return type() == PermissionContext.Type.SYSTEM || permissionLevel() >= PermissionLevel.GAMEMASTERS
        return player.level().server.playerList.isOp(player.nameAndId())
    }
