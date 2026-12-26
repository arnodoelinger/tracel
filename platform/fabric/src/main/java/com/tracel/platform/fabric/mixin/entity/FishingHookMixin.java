package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.ActorWatch;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.FishingHook;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * What hangs on a hook.
 */
@Mixin(FishingHook.class)
abstract class FishingHookMixin {
    @Inject(method = "pullEntity", at = @At("HEAD"))
    private void tracel$pull(Entity caught, CallbackInfo info) {
        ActorWatch.pulled((FishingHook) (Object) this, caught);
    }
}
