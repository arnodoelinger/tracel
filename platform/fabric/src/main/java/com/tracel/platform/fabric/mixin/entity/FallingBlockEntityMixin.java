package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

/**
 * A block that comes loose.
 */
@Mixin(FallingBlockEntity.class)
abstract class FallingBlockEntityMixin {
    @WrapMethod(method = "fall")
    private static FallingBlockEntity tracel$fall(Level level, BlockPos at, BlockState state, Operation<FallingBlockEntity> original) {
        return BlockWatch.falling(level, at, state, () -> original.call(level, at, state));
    }
}
