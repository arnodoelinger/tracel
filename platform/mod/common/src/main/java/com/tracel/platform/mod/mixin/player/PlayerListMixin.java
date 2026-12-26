package com.tracel.platform.mod.mixin.player;

import com.tracel.platform.mod.capture.PlayerWatch;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Players that come, go, come back from the dead and talk.
 */
@Mixin(PlayerList.class)
abstract class PlayerListMixin {
    @Inject(method = "placeNewPlayer", at = @At("TAIL"))
    private void tracel$join(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo info) {
        PlayerWatch.joined(player);
    }

    @Inject(method = "remove", at = @At("HEAD"))
    private void tracel$leave(ServerPlayer player, CallbackInfo info) {
        PlayerWatch.left(player);
    }

    @Inject(method = "respawn", at = @At("RETURN"))
    private void tracel$respawn(
        ServerPlayer before,
        boolean alive,
        Entity.RemovalReason reason,
        CallbackInfoReturnable<ServerPlayer> info
    ) {
        PlayerWatch.respawned(before, info.getReturnValue());
    }

    // Past the point where another mod may have silenced them
    @Inject(
        method = "broadcastChatMessage(Lnet/minecraft/network/chat/PlayerChatMessage;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/network/chat/ChatType$Bound;)V",
        at = @At("TAIL")
    )
    private void tracel$say(PlayerChatMessage message, ServerPlayer player, ChatType.Bound type, CallbackInfo info) {
        PlayerWatch.said(player, message);
    }
}
