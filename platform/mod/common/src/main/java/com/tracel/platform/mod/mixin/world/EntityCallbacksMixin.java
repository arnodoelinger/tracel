package com.tracel.platform.mod.mixin.world;

import com.tracel.platform.mod.capture.WorldWatch;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Entities that come and go with their chunks, or for good.
 */
@Mixin(targets = "net.minecraft.server.level.ServerLevel$EntityCallbacks")
abstract class EntityCallbacksMixin {
    @Inject(method = "onTrackingStart(Lnet/minecraft/world/entity/Entity;)V", at = @At("TAIL"))
    private void tracel$appear(Entity entity, CallbackInfo info) {
        WorldWatch.appeared(entity);
    }

    @Inject(method = "onTrackingEnd(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"))
    private void tracel$leave(Entity entity, CallbackInfo info) {
        WorldWatch.left(entity);
    }
}
