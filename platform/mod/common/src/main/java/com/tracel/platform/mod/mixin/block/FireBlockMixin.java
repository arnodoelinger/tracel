package com.tracel.platform.mod.mixin.block;

import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.mod.capture.RollbackWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Fire does not eat what a running rollback puts back.
 */
@Mixin(FireBlock.class)
abstract class FireBlockMixin {
    @Inject(method = "checkBurnOut", at = @At("HEAD"), cancellable = true)
    private void tracel$burn(CallbackInfo info, @Local(argsOnly = true) Level level, @Local(argsOnly = true) BlockPos at) {
        if (RollbackWatch.held(level, at)) info.cancel();
    }
}
