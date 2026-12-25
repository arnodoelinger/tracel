package com.tracel.platform.fabric.command

import com.mojang.serialization.JsonOps
import com.tracel.api.world.BlockPlace
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.command.tree.Permission
import com.tracel.platform.fabric.server.worldId
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.json.JSONOptions
import net.kyori.adventure.translation.GlobalTranslator
import net.minecraft.SharedConstants
import net.minecraft.commands.CommandSourceStack
import net.minecraft.network.chat.ComponentSerialization
import java.util.*
import net.minecraft.network.chat.Component as GameComponent

private val JSON: GsonComponentSerializer by lazy {
    val version = SharedConstants.getCurrentVersion().dataVersion().version()
    GsonComponentSerializer.builder().options(JSONOptions.byDataVersion().at(version)).build()
}

/**
 * Whoever ran a command on `Fabric`.
 */
internal class FabricCaller(private val source: CommandSourceStack) : Caller {
    private val screen = object : Audience {
        override fun sendMessage(message: Component) = source.sendSystemMessage(shown(message))

        override fun sendActionBar(message: Component) {
            source.player?.sendOverlayMessage(shown(message))
        }
    }

    override val uuid: UUID? get() = source.player?.uuid
    override val name: String get() = source.textName
    override val locale: Locale
        get() = source.player?.let { Locale.forLanguageTag(it.clientInformation().language().replace('_', '-')) } ?: Locale.ENGLISH
    override val place: BlockPlace?
        get() = source.player?.let { player ->
            val at = player.blockPosition()
            BlockPlace(
                world = player.level().worldId.uuid,
                x = at.x,
                y = at.y,
                z = at.z,
            )
        }

    override fun may(permission: Permission): Boolean = source.permissionContext.may(permission)

    override fun audience(): Audience = screen

    // The game knows neither our texts nor MiniMessage, so it gets them translated
    private fun shown(message: Component): GameComponent {
        val json = JSON.serializeToTree(GlobalTranslator.render(message, locale))
        val ops = source.server.registryAccess().createSerializationContext(JsonOps.INSTANCE)
        return ComponentSerialization.CODEC.parse(ops, json).getOrThrow()
    }
}
