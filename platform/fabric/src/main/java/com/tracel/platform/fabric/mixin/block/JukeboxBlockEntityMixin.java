package com.tracel.platform.fabric.mixin.block;

import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.world.Container;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Discs that come and go.
 */
@Mixin(JukeboxBlockEntity.class)
abstract class JukeboxBlockEntityMixin {
    @Inject(method = "popOutTheItem", at = @At("HEAD"))
    private void tracel$eject(CallbackInfo info) {
        CargoWatch.ejecting((JukeboxBlockEntity) (Object) this);
    }

    //? if >=26.4 {
    @Inject(method = "advancePlaylist", at = @At("HEAD"))
    private void tracel$advance(Container chest, int slot, CallbackInfo info) {
        CargoWatch.advanced((JukeboxBlockEntity) (Object) this);
    }
    //?}
}
