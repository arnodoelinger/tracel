package com.tracel.platform.fabric.capture.actor

import com.tracel.engine.model.event.EventKind
import com.tracel.platform.fabric.capture.block.id
import com.tracel.platform.fabric.capture.block.isBed
import net.fabricmc.fabric.api.entity.event.v1.EntitySleepEvents
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents
import net.fabricmc.fabric.api.event.player.UseBlockCallback
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.InteractionHand
import net.minecraft.world.InteractionResult
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.entity.BeaconBlockEntity

/**
 * What players say, when they come and go, how they die and where they sleep.
 *
 * Events cannot be taken back here, so they are registered once and ask [now] for what runs.
 */
internal class ActorEvents(private val now: () -> ActorCapture?) {
    fun register() {
        ServerMessageEvents.CHAT_MESSAGE.register { message, player, _ ->
            now()?.write(EventKind.CHAT, player, message.decoratedContent().string)
        }
        ServerPlayConnectionEvents.JOIN.register { joined, _, _ ->
            now()?.run {
                write(EventKind.JOIN, joined.player, null)
                mode(joined.player)
            }
        }
        ServerPlayConnectionEvents.DISCONNECT.register { gone, _ -> now()?.write(EventKind.QUIT, gone.player, null) }
        ServerLivingEntityEvents.AFTER_DEATH.register { entity, source -> if (entity is ServerPlayer) now()?.died(entity, source) }
        EntitySleepEvents.START_SLEEPING.register { entity, bed ->
            if (entity is ServerPlayer) now()?.write(EventKind.SLEEP, entity, entity.level().getBlockState(bed).block.id, bed)
        }
        UseBlockCallback.EVENT.register { player, _, hand, hit ->
            if (player is ServerPlayer && hand == InteractionHand.MAIN_HAND) now()?.clicked(player, hit.blockPos)
            InteractionResult.PASS
        }
    }

    private fun ActorCapture.clicked(player: ServerPlayer, at: BlockPos) {
        val level = player.level()
        val state = level.getBlockState(at)
        when {
            state.isBed -> write(EventKind.CLICK, player, state.block.id, at)
            state.block === Blocks.LODESTONE && player.mainHandItem.`is`(Items.COMPASS) -> compassSet(player, at)
            level.getBlockEntity(at) is BeaconBlockEntity -> beaconOpened(player, at)
        }
    }
}
