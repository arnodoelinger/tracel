package com.tracel.platform.fabric.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Blocks a piston takes along.
 */
@Mixin(PistonBaseBlock.class)
abstract class PistonBaseBlockMixin {
    @WrapOperation(
        method = "moveBlocks",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/piston/PistonStructureResolver;resolve()Z")
    )
    private boolean tracel$push(
        PistonStructureResolver blocks,
        Operation<Boolean> original,
        @Local(argsOnly = true) Level level,
        @Local(argsOnly = true) BlockPos at
    ) {
        boolean moves = original.call(blocks);
        if (moves) CargoWatch.pushed(level, at, blocks.getToPush(), blocks.getPushDirection());
        return moves;
    }
}
