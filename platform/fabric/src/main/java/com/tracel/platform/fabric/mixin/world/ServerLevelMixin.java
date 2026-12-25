package com.tracel.platform.fabric.mixin.world;

import org.jspecify.annotations.Nullable;
import net.minecraft.util.ProgressListener;
import com.tracel.platform.fabric.capture.RollbackWatch;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tracel.platform.fabric.capture.Act;
import com.tracel.platform.fabric.capture.Acting;
import com.tracel.platform.fabric.capture.BlockWatch;
import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Whoever has a turn in a world: blocks, fluids, the weather, entities.
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
    @WrapMethod(method = "tickBlock")
    private void tracel$block(BlockPos at, Block block, Operation<Void> original) {
        Acting.run(new Act.BlockTurn(at, level().getBlockState(at)), () -> original.call(at, block));
    }

    @WrapMethod(method = "tickFluid")
    private void tracel$fluid(BlockPos at, Fluid fluid, Operation<Void> original) {
        if (RollbackWatch.dams(level(), at, at)) return;
        Acting.run(new Act.FluidTurn(at), () -> original.call(at, fluid));
    }

    @WrapMethod(method = "tickPrecipitation")
    private void tracel$weather(BlockPos at, Operation<Void> original) {
        Acting.run(Act.Weather.INSTANCE, () -> original.call(at));
    }

    @WrapMethod(method = "tickNonPassenger")
    private void tracel$entity(Entity entity, Operation<Void> original) {
        Acting.run(new Act.Living(entity), () -> original.call(entity));
    }

    @WrapMethod(method = "tickPassenger")
    private void tracel$passenger(Entity vehicle, Entity entity, Operation<Void> original) {
        Acting.run(new Act.Living(entity), () -> original.call(vehicle, entity));
    }

    @WrapMethod(method = "doBlockEvent")
    private boolean tracel$event(BlockEventData event, Operation<Boolean> original) {
        return BlockWatch.eventful(level(), event, () -> original.call(event));
    }

    @WrapOperation(
        method = "tickChunk",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/state/BlockState;randomTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"
        )
    )
    private void tracel$blockAtRandom(BlockState state, ServerLevel level, BlockPos at, RandomSource random, Operation<Void> original) {
        Acting.run(new Act.BlockTurn(at, state), () -> original.call(state, level, at, random));
    }

    @WrapOperation(
        method = "tickChunk",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/material/FluidState;randomTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"
        )
    )
    private void tracel$fluidAtRandom(FluidState state, ServerLevel level, BlockPos at, RandomSource random, Operation<Void> original) {
        Acting.run(new Act.FluidTurn(at), () -> original.call(state, level, at, random));
    }

    @WrapMethod(method = "save")
    private void tracel$save(@Nullable ProgressListener progress, boolean flush, boolean skip, Operation<Void> original) {
        original.call(progress, flush, skip);
        if (!skip) RollbackWatch.saved(level());
    }

    private ServerLevel level() {
        return (ServerLevel) (Object) this;
    }

    @WrapMethod(method = "addEntity")
    private boolean tracel$come(Entity entity, Operation<Boolean> original) {
        boolean came = original.call(entity);
        if (came) EntityWatch.came(entity);
        return came;
    }

    // Whoever travels was here before
    @WrapMethod(method = "addDuringTeleport")
    private void tracel$arrive(Entity entity, Operation<Void> original) {
        Acting.run(Act.Settling.INSTANCE, () -> original.call(entity));
    }
}
