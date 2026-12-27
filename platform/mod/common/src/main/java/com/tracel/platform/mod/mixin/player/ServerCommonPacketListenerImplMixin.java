package com.tracel.platform.mod.mixin.player;

import com.tracel.platform.mod.command.CommandWatch;
import com.tracel.platform.mod.watch.PlayerWatch;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Clicks on texts and dialogs of ours, and players who are thrown out.
 */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class ServerCommonPacketListenerImplMixin {
    @Inject(method = "handleCustomClickAction", at = @At("TAIL"))
    private void tracel$click(ServerboundCustomClickActionPacket packet, CallbackInfo info) {
        if ((Object) this instanceof ServerGamePacketListenerImpl game) {
            CommandWatch.clicked(game.player, packet.id(), packet.payload().orElse(null));
        }
    }

    @Inject(method = "disconnect(Lnet/minecraft/network/DisconnectionDetails;)V", at = @At("HEAD"))
    private void tracel$kick(DisconnectionDetails details, CallbackInfo info) {
        if ((Object) this instanceof ServerGamePacketListenerImpl game) PlayerWatch.kicked(game.player, details.reason());
    }
}
