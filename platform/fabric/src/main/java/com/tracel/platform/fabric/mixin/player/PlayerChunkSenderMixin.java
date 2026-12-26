package com.tracel.platform.fabric.mixin.player;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.RollbackWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.PlayerChunkSender;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Real blocks reach a player who looks at the past.
 */
@Mixin(PlayerChunkSender.class)
abstract class PlayerChunkSenderMixin {
    @WrapMethod(method = "sendChunk")
    private static void tracel$send(ServerGamePacketListenerImpl to, ServerLevel level, LevelChunk chunk, Operation<Void> original) {
        original.call(to, level, chunk);
        RollbackWatch.sent(to.player, chunk.getPos().x(), chunk.getPos().z());
    }
}
