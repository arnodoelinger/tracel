package com.tracel.platform.fabric.mixin.block;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.RollbackWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.LavaFluid;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Fluids stay out of what a running rollback puts back.
 */
@Mixin({FlowingFluid.class, LavaFluid.class})
abstract class FlowingFluidMixin {
    @WrapMethod(method = "spreadTo")
    private void tracel$flow(
        LevelAccessor level,
        BlockPos at,
        BlockState state,
        Direction way,
        FluidState fluid,
        Operation<Void> original
    ) {
        if (!RollbackWatch.dams(level, at.relative(way.getOpposite()), at)) original.call(level, at, state, way, fluid);
    }
}
