package com.tracel.platform.mod.command

import net.kyori.adventure.bossbar.BossBar
import net.kyori.adventure.text.Component
import net.minecraft.server.level.ServerBossEvent
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.BossEvent
import java.util.*
import java.util.concurrent.ConcurrentHashMap

private val SHOWN = ConcurrentHashMap<Pair<UUID, BossBar>, ShownBar>()

/**
 * Shows [bar] to this player, and every change made to it from then on.
 */
internal fun ServerPlayer.show(bar: BossBar) {
    val shown = ShownBar(this, bar)
    if (SHOWN.putIfAbsent(uuid to bar, shown) != null) return
    val _ = bar.addListener(shown)
    shown.event.addPlayer(this)
}

/**
 * Takes away what [show] showed.
 */
internal fun ServerPlayer.hide(bar: BossBar) {
    val shown = SHOWN.remove(uuid to bar) ?: return
    val _ = bar.removeListener(shown)
    shown.event.removeAllPlayers()
}

private class ShownBar(private val player: ServerPlayer, bar: BossBar) : BossBar.Listener {
    val event = ServerBossEvent(
        /* id = */ UUID.randomUUID(),
        /* name = */ shown(bar.name()),
        /* color = */ BossEvent.BossBarColor.valueOf(bar.color().name),
        /* overlay = */ BossEvent.BossBarOverlay.valueOf(bar.overlay().name),
    ).also { it.progress = bar.progress() }

    override fun bossBarNameChanged(bar: BossBar, old: Component, new: Component) {
        event.name = shown(new)
    }

    override fun bossBarProgressChanged(bar: BossBar, old: Float, new: Float) {
        event.progress = new
    }

    override fun bossBarColorChanged(bar: BossBar, old: BossBar.Color, new: BossBar.Color) {
        event.color = BossEvent.BossBarColor.valueOf(new.name)
    }

    private fun shown(name: Component) = player.level().server.shown(name, player.locale)
}
