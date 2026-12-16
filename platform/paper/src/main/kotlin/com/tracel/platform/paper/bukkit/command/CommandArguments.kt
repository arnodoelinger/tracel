package com.tracel.platform.paper.bukkit.command

import com.mojang.brigadier.context.CommandContext
import com.tracel.annotations.Unstable
import io.papermc.paper.command.brigadier.CommandSourceStack
import org.bukkit.Bukkit
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.util.BlockVector

internal fun CommandContext<CommandSourceStack>.argument(name: String): Any? =
    runCatching { getArgument(name, Any::class.java) }.getOrNull()

internal fun CommandContext<CommandSourceStack>.has(literal: String): Boolean = nodes.any { it.node.name == literal }

@Unstable
internal fun CommandContext<CommandSourceStack>.blockPos(vararg names: String): BlockVector? {
    val pos = names.firstNotNullOfOrNull(::argument)?.call("getBlockPos", source) ?: return null
    return BlockVector(pos.call("getX") as Int, pos.call("getY") as Int, pos.call("getZ") as Int)
}

internal fun CommandContext<CommandSourceStack>.world(name: String): World? {
    val key = nodes.firstOrNull { it.node.name == name }?.range?.get(input) ?: return source.location.world
    return NamespacedKey.fromString(key)?.let(Bukkit::getWorld)
}

@Unstable
internal fun CommandContext<CommandSourceStack>.entities(vararg names: String): List<Entity>? =
    (names.firstNotNullOfOrNull(::argument)?.call("findEntities", source) as List<*>?)?.map { it!!.call("getBukkitEntity") as Entity }

private fun Any.call(method: String, vararg args: Any): Any =
    javaClass.getMethod(method, *args.map { it.javaClass }.toTypedArray()).invoke(this, *args)
