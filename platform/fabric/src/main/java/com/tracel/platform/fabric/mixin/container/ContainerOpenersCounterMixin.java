package com.tracel.platform.fabric.mixin.container;

import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Whoever looks into a chest.
 */
@Mixin(ContainerOpenersCounter.class)
abstract class ContainerOpenersCounterMixin {
    @Inject(method = "incrementOpeners", at = @At("HEAD"))
    private void tracel$open(LivingEntity who, Level level, BlockPos at, BlockState state, double range, CallbackInfo info) {
        CargoWatch.opening(who, level, at);
    }

    @Inject(method = "decrementOpeners", at = @At("HEAD"))
    private void tracel$close(LivingEntity who, Level level, BlockPos at, BlockState state, CallbackInfo info) {
        CargoWatch.closing(who, level, at);
    }
}
