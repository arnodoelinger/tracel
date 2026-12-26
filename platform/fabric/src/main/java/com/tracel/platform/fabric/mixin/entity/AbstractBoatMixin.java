package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Boats on a leash.
 */
@Mixin(AbstractBoat.class)
abstract class AbstractBoatMixin {
    @Inject(method = "setLeashData", at = @At("HEAD"))
    private void tracel$leash(Leashable.@Nullable LeashData leash, CallbackInfo info) {
        EntityWatch.changing((AbstractBoat) (Object) this);
    }
}
