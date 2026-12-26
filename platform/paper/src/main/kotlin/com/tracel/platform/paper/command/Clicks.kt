package com.tracel.platform.paper.command

import net.kyori.adventure.audience.Audience
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.event.ClickEvent
import org.bukkit.entity.Player
import java.util.*

/**
 * [text] that runs [click] for every player who clicks it.
 */
internal fun clickable(text: Component, click: (UUID, Audience) -> Unit): Component = text.clickEvent(
    ClickEvent.callback(
        { audience: Audience -> (audience as? Player)?.let { click(it.uniqueId, it) } },
        ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).build(),
    ),
)
