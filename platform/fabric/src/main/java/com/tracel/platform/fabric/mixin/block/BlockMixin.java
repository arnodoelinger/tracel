package com.tracel.platform.fabric.mixin.block;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.CargoWatch;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.Supplier;

/**
 * Blocks that turn into items, and those that let some out.
 */
@Mixin(Block.class)
abstract class BlockMixin {
    private static final String STATE = "Lnet/minecraft/world/level/block/state/BlockState;";
    private static final String POS = "Lnet/minecraft/core/BlockPos;";
    private static final String TILE = "Lnet/minecraft/world/level/block/entity/BlockEntity;";
    private static final String ITEM = "Lnet/minecraft/world/item/ItemStack;";

    @WrapMethod(method = "dropResources(" + STATE + "Lnet/minecraft/world/level/Level;" + POS + ")V")
    private static void tracel$fall(BlockState state, Level level, BlockPos at, Operation<Void> original) {
        CargoWatch.falling(level, at, state, () -> original.call(state, level, at));
    }

    @WrapMethod(method = "dropResources(" + STATE + "Lnet/minecraft/world/level/LevelAccessor;" + POS + TILE + ")V")
    private static void tracel$fall(
        BlockState state,
        LevelAccessor level,
        BlockPos at,
        @Nullable BlockEntity tile,
        Operation<Void> original
    ) {
        CargoWatch.falling(level, at, state, () -> original.call(state, level, at, tile));
    }

    @WrapMethod(
        method = "dropResources(" + STATE + "Lnet/minecraft/world/level/Level;" + POS + TILE + "Lnet/minecraft/world/entity/Entity;" + ITEM + ")V"
    )
    private static void tracel$fall(
        BlockState state,
        Level level,
        BlockPos at,
        @Nullable BlockEntity tile,
        @Nullable Entity breaker,
        ItemStack tool,
        Operation<Void> original
    ) {
        CargoWatch.falling(level, at, state, () -> original.call(state, level, at, tile, breaker, tool));
    }

    @WrapMethod(method = "popResource(Lnet/minecraft/world/level/Level;Ljava/util/function/Supplier;" + ITEM + ")V")
    private static void tracel$pop(Level level, Supplier<ItemEntity> maker, ItemStack stack, Operation<Void> original) {
        GroundWatch.popping(() -> original.call(level, maker, stack));
    }
}
