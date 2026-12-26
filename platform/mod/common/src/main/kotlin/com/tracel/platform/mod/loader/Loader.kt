package com.tracel.platform.mod.loader

import com.tracel.platform.common.api.ApiHost
import com.tracel.platform.common.command.tree.Permission
import net.minecraft.commands.CommandSourceStack
import net.minecraft.world.entity.Entity
import java.nio.file.Path
import java.util.*
import java.util.function.Predicate

/**
 * The one that runs us.
 */
lateinit var LOADER: Loader internal set

/**
 * What a mod loader does its own way. All the rest is the game, the same under each of them.
 */
interface Loader {
    /**
     * Version of `Tracel`.
     */
    val version: String

    val authors: List<String>

    /**
     * Where mods keep their configs.
     */
    val configs: Path

    /**
     * The mods of this server. `Tracel` itself answers for what belongs to none of them.
     */
    val mods: ApiHost

    /**
     * Whether [source] has the right to [permission]: a permission mod decides, or else [mayByDefault].
     */
    fun may(source: CommandSourceStack, permission: Permission): Boolean

    /**
     * [check] as the game takes it since 26.4, when it began to ask without a [CommandSourceStack].
     */
    fun asking(check: ((Permission) -> Boolean) -> Boolean): Predicate<CommandSourceStack>

    /**
     * Whom [mark] wrote on [entity], `null` if it never did.
     */
    fun marked(entity: Entity): UUID?

    /**
     * Writes [by] on [entity]. It is saved with it.
     */
    fun mark(entity: Entity, by: UUID)
}
