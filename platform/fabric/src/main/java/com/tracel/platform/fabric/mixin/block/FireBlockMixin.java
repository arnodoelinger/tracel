package com.tracel.platform.fabric.mixin.block;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.RollbackWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Fire does not eat what a running rollback puts back.
 */
@Mixin(FireBlock.class)
abstract class FireBlockMixin {
    @WrapMethod(method = "checkBurnOut")
    private void tracel$burn(Level level, BlockPos at, int odds, RandomSource random, int age, Operation<Void> original) {
        if (!RollbackWatch.held(level, at)) original.call(level, at, odds, random, age);
    }
}
