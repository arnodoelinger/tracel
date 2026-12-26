package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.world.entity.monster.Creeper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Creepers lit by hand.
 */
@Mixin(Creeper.class)
abstract class CreeperMixin {
    @Inject(method = "ignite", at = @At("HEAD"))
    private void tracel$light(CallbackInfo info) {
        EntityWatch.lit((Creeper) (Object) this);
    }
}
