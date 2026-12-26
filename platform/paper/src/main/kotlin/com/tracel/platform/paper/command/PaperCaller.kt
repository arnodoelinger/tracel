package com.tracel.platform.paper.command

import com.tracel.api.paper.place
import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import net.kyori.adventure.audience.Audience
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.permissions.Permissible
import java.util.*

/**
 * The player who ran the command, `null` for the console.
 */
internal val Caller.player: Player? get() = (this as PaperCaller).sender as? Player

/**
 * Whoever ran a command on `Paper`.
 */
internal class PaperCaller(val sender: CommandSender) : Caller {
    override val uuid: UUID? get() = (sender as? Player)?.uniqueId
    override val name: String get() = sender.name
    override val locale: Locale get() = (sender as? Player)?.locale() ?: Locale.ENGLISH
    override val place: BlockPlace? get() = (sender as? Player)?.location?.place

    override fun may(permission: Permission): Boolean = sender.has(permission)

    override fun audience(): Audience = sender
}

/**
 * Whether [this] holds [permission].
 */
fun Permissible.has(permission: Permission): Boolean = hasPermission(permission.node)
