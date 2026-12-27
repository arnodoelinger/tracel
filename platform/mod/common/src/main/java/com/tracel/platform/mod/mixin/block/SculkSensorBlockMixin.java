package com.tracel.platform.mod.mixin.block;

import com.tracel.platform.mod.watch.BlockWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SculkSensorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sculk sensors that hear somebody.
 */
@Mixin(SculkSensorBlock.class)
abstract class SculkSensorBlockMixin {
    @Inject(method = "activate", at = @At("HEAD"))
    private void tracel$hear(@Nullable Entity entity, Level level, BlockPos at, BlockState state, int power, int frequency, CallbackInfo info) {
        BlockWatch.heard(entity, level, at);
    }
}
