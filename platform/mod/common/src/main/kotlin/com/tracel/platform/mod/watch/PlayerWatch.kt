package com.tracel.platform.mod.watch

import com.tracel.engine.model.event.EventKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.platform.common.maintenance.Welcome
import com.tracel.platform.game.block.id
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.mod.capture.items.ItemCapture
import com.tracel.platform.mod.command.InspectWatch
import com.tracel.platform.mod.command.ModCaller
import net.minecraft.core.BlockPos
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.PlayerChatMessage
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.damagesource.DamageSource

/**
 * Where the mixins report who comes and goes, what they say, how they die
 * and where they sleep.
 *
 * Without [live] nothing is written.
 */
internal object PlayerWatch {
    @Volatile
    var live: Watching? = null

    /**
     * Who has to hear of players.
     */
    class Watching(val actors: ActorCapture, val items: ItemCapture, val welcome: Welcome)

    @JvmStatic
    fun joined(player: ServerPlayer) {
        val now = live ?: return
        now.welcome.joined(ModCaller(player.createCommandSourceStack()))
        now.actors.joined(player)
        now.actors.mode(player)
        RollbackWatch.joined(player)
    }

    @JvmStatic
    fun left(player: ServerPlayer) {
        val now = live ?: return
        InspectWatch.left(player)
        now.actors.left(player)
        now.items.eviction.left(listOf(HolderId.Player(player.uuid), HolderId.PlayerStash(player.uuid)))
        RollbackWatch.left(player)
    }

    @JvmStatic
    fun kicked(player: ServerPlayer, reason: Component) {
        live?.actors?.kicked(player, reason)
    }

    /**
     * [player] is who [before] is after a death, or after the end.
     */
    @JvmStatic
    fun respawned(before: ServerPlayer, player: ServerPlayer) {
        val now = live ?: return
        now.items.material.reads.respawned(player.uuid)
        if (before.isDeadOrDying) now.actors.write(EventKind.RESPAWN, player, null)
        RollbackWatch.respawned(before, player)
    }

    /**
     * [player] came here [from] another world.
     */
    @JvmStatic
    fun travelled(player: ServerPlayer, from: ServerLevel) {
        val now = live ?: return
        if (!now.items.logs(from)) now.items.material.reads.scheduleRebaseline(now.items.pockets(player))
        RollbackWatch.left(player)
    }

    @JvmStatic
    fun said(player: ServerPlayer, message: PlayerChatMessage) {
        live?.actors?.write(EventKind.CHAT, player, message.decoratedContent().string)
    }

    @JvmStatic
    fun died(player: ServerPlayer, source: DamageSource) {
        live?.actors?.died(player, source)
    }

    @JvmStatic
    fun slept(player: ServerPlayer, bed: BlockPos) {
        live?.actors?.write(EventKind.SLEEP, player, player.level().getBlockState(bed).block.id, bed)
    }
}
