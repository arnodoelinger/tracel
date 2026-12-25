package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Carts with TNT whose fuse is lit.
 */
@Mixin(MinecartTNT.class)
abstract class MinecartTNTMixin {
    @Inject(method = "primeFuse", at = @At("HEAD"))
    private void tracel$light(@Nullable DamageSource source, CallbackInfo info) {
        EntityWatch.lit((MinecartTNT) (Object) this, source);
    }
}
