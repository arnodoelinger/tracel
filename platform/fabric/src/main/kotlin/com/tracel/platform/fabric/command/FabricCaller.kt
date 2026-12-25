package com.tracel.platform.fabric.command

import com.tracel.api.fabric.place
import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.level.ServerPlayer
import java.util.*

/**
 * Whoever ran a command on `Fabric`.
 */
internal class FabricCaller(private val source: CommandSourceStack) : Caller {
    private val screen = object : Audience {
        override fun sendMessage(message: Component) = source.sendSystemMessage(source.server.shown(message, locale))
    }

    /**
     * The player, `null` for the console or a command block.
     */
    val player: ServerPlayer? get() = source.player

    override val uuid: UUID? get() = player?.uuid
    override val name: String get() = source.textName
    override val locale: Locale get() = player?.locale ?: Locale.ENGLISH
    override val place: BlockPlace? get() = player?.let { it.level().place(it.blockPosition()) }

    override fun may(permission: Permission): Boolean = source.permissionContext.may(permission)

    override fun audience(): Audience = player?.let(::PlayerScreen) ?: screen
}
