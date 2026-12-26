package com.tracel.platform.neoforge

import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.mod.loader.mayByDefault
//? if >=26.4 {
//?} else {
/*import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.level.ServerPlayer
*///?}
import net.minecraft.server.permissions.PermissionSetSupplier
import net.minecraft.server.permissions.Permissions
import net.neoforged.neoforge.server.permission.PermissionAPI
import net.neoforged.neoforge.server.permission.nodes.PermissionNode
import net.neoforged.neoforge.server.permission.nodes.PermissionTypes

/**
 * The rights of `Tracel` as `NeoForge` hands them to permission mods.
 */
internal object NeoForgeRights {
    private val known = Permission.entries.associateWith { permission ->
        val [namespace, path] = permission.node.split('.', limit = 2)
        PermissionNode(namespace, path, PermissionTypes.BOOLEAN, { who, _, _ -> byDefault(permission, who) })
    }

    private val isReady: Boolean get() = PermissionAPI.getActivePermissionHandler() != null

    private val PermissionSetSupplier?.isTrusted: Boolean
        get() = this?.permissions()?.hasPermission(Permissions.COMMANDS_GAMEMASTER) == true

    val nodes: Collection<PermissionNode<Boolean>> get() = known.values

    //? if >=26.4 {
    fun may(who: PermissionSetSupplier, permission: Permission): Boolean =
        if (isReady) who.getPermission(known.getValue(permission)) else byDefault(permission, who)

    private fun byDefault(permission: Permission, who: PermissionSetSupplier?): Boolean =
        mayByDefault(permission, who?.player()) { who.isTrusted }
    //?} else {
    /*fun may(who: CommandSourceStack, permission: Permission): Boolean {
        val player = who.player
        return if (isReady && player != null) PermissionAPI.getPermission(player, known.getValue(permission))
        else mayByDefault(permission, player) { who.isTrusted }
    }

    // Without a player nobody is asked about here
    private fun byDefault(permission: Permission, who: ServerPlayer?): Boolean = mayByDefault(permission, who) { false }
    *///?}
}
