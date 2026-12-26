package com.tracel.platform.fabric.mixin.player;

import com.tracel.platform.fabric.command.CommandWatch;
import net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Clicks on texts and dialogs of ours.
 */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class ServerCommonPacketListenerImplMixin {
    @Inject(method = "handleCustomClickAction", at = @At("TAIL"))
    private void tracel$click(ServerboundCustomClickActionPacket packet, CallbackInfo info) {
        if ((Object) this instanceof ServerGamePacketListenerImpl game) {
            CommandWatch.clicked(game.player, packet.id(), packet.payload().orElse(null));
        }
    }
}
