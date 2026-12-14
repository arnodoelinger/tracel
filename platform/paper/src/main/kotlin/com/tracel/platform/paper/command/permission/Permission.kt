package com.tracel.platform.paper.command.permission

import org.bukkit.permissions.Permissible

/**
 * Every permission `Tracel` asks for.
 */
enum class Permission(val node: String) {
    LOOKUP("tracel.lookup"),
    INSPECT("tracel.inspect"),
    NEAR("tracel.near"),
    PLAYER("tracel.player"),
    PRESET("tracel.preset"),
    PRESET_GLOBAL("tracel.preset.global"),
    ROLLBACK("tracel.rollback"),
    STATUS("tracel.status"),
    DATA("tracel.data"),
    DEVELOPER("tracel.developer"),
}

/**
 * Whether this sender holds [permission].
 */
fun Permissible.has(permission: Permission): Boolean = hasPermission(permission.node)
