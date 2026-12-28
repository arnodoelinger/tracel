package com.tracel.platform.mod.command

import com.mojang.brigadier.Message
import com.mojang.brigadier.suggestion.Suggestion
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.serialization.JsonOps
import com.tracel.platform.common.util.text.plainEnglish
import net.kyori.adventure.audience.Audience
import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.sound.Sound
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.TranslatableComponent
import net.kyori.adventure.text.flattener.ComponentFlattener
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer
import net.kyori.adventure.text.serializer.json.JSONOptions
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.kyori.adventure.translation.GlobalTranslator
import net.minecraft.SharedConstants
import net.minecraft.core.Holder
import net.minecraft.network.chat.ComponentSerialization
import net.minecraft.network.protocol.game.ClientboundSoundPacket
import net.minecraft.resources.Identifier
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvent
import net.minecraft.sounds.SoundSource
import java.util.*
import net.minecraft.network.chat.Component as GameComponent

private val JSON: GsonComponentSerializer by lazy {
    val version = SharedConstants.getCurrentVersion().dataVersion().version()
    GsonComponentSerializer.builder().options(JSONOptions.byDataVersion().at(version)).build()
}

/**
 * Text as plain words, with the names the game has for its things.
 */
internal val gameWords: PlainTextComponentSerializer = PlainTextComponentSerializer.builder().flattener(
    ComponentFlattener.basic().toBuilder()
        .mapper(TranslatableComponent::class.java) { GameComponent.translatableWithFallback(it.key(), it.fallback()).string }
        .build()
).build()

/**
 * A tooltip whose language is not known yet.
 */
internal class Tooltip(val text: Component) : Message {
    override fun getString(): String = text.plainEnglish()
}

internal val ServerPlayer.locale: Locale
    get() = Locale.forLanguageTag(clientInformation().language().replace('_', '-'))

/**
 * [text] as the game has it. It knows neither our texts nor MiniMessage, so it gets them in the language of [locale].
 */
internal fun MinecraftServer.shown(text: Component, locale: Locale): GameComponent {
    val json = JSON.serializeToTree(GlobalTranslator.render(text, locale))
    val ops = registryAccess().createSerializationContext(JsonOps.INSTANCE)
    return ComponentSerialization.CODEC.parse(ops, json).getOrThrow()
}

/**
 * These suggestions with their tooltips in the language of [player].
 */
internal fun Suggestions.shownTo(player: ServerPlayer): Suggestions {
    if (list.none { it.tooltip is Tooltip }) return this
    return Suggestions(range, list.map { one ->
        val tooltip = one.tooltip as? Tooltip ?: return@map one
        Suggestion(one.range, one.text, player.level().server.shown(tooltip.text, player.locale))
    })
}

/**
 * This player as the one our texts and sounds go to.
 */
internal class PlayerScreen(private val player: ServerPlayer) : Audience {
    override fun sendMessage(message: Component) = player.sendSystemMessage(shown(message))

    override fun sendActionBar(message: Component) = player.sendOverlayMessage(shown(message))

    override fun showBossBar(bar: BossBar) = player.show(bar)

    override fun hideBossBar(bar: BossBar) = player.hide(bar)

    override fun playSound(sound: Sound) {
        val event = SoundEvent.createVariableRangeEvent(Identifier.parse(sound.name().asString()))
        player.connection.send(
            ClientboundSoundPacket(
                /* sound = */ Holder.direct(event),
                /* source = */ SoundSource.valueOf(sound.source().name.let { if (it == "RECORD") "RECORDS" else it }),
                /* x = */ player.x,
                /* y = */ player.y,
                /* z = */ player.z,
                /* volume = */ sound.volume(),
                /* pitch = */ sound.pitch(),
                /* seed = */ sound.seed().orElseGet { player.random.nextLong() },
            ),
        )
    }

    private fun shown(message: Component): GameComponent = player.level().server.shown(message, player.locale)
}
