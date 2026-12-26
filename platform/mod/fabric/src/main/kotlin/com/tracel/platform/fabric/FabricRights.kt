package com.tracel.platform.fabric

import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.mod.loader.mayByDefault
import net.fabricmc.fabric.api.permission.v1.PermissionContext
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.permissions.PermissionLevel

/**
 * The rights of `Tracel` as `Fabric` asks permission mods for them.
 */
internal object FabricRights {
    fun may(who: PermissionContext, permission: Permission): Boolean {
        val [namespace, path] = permission.node.split('.', limit = 2)
        return who.checkPermission(Identifier.fromNamespaceAndPath(namespace, path), byDefault(permission, who))
    }

    private fun byDefault(permission: Permission, who: PermissionContext): Boolean =
        mayByDefault(permission, who.get(PermissionContext.ENTITY) as? ServerPlayer) { who.isTrusted }

    private val PermissionContext.isTrusted: Boolean
        get() = type() == PermissionContext.Type.SYSTEM || permissionLevel() >= PermissionLevel.GAMEMASTERS
}
