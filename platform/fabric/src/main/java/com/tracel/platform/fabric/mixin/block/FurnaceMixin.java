package com.tracel.platform.fabric.mixin.block;

import com.tracel.platform.fabric.capture.RollbackWatch;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Furnaces at work.
 */
@Mixin(AbstractFurnaceBlockEntity.class)
abstract class FurnaceMixin {
    private static final String BURN =
        "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;" +
            "burn(Lnet/minecraft/core/NonNullList;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/item/ItemStack;)V";

    //? if >=26.3 {
    private static final String FUEL =
        "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;" +
            "consumeFuel(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/NonNullList;Lnet/minecraft/world/item/ItemStack;)V";
    //?} else {
    /*private static final String FUEL =
        "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;" +
            "consumeFuel(Lnet/minecraft/core/NonNullList;Lnet/minecraft/world/item/ItemStack;)V";
    *///?}

    @Inject(method = "serverTick", at = @At("HEAD"), cancellable = true)
    private static void tracel$hold(
        ServerLevel level,
        BlockPos at,
        BlockState state,
        AbstractFurnaceBlockEntity furnace,
        CallbackInfo info
    ) {
        if (RollbackWatch.frozen(level, at)) info.cancel();
    }

    @Inject(method = "serverTick", at = @At(value = "INVOKE", target = FUEL))
    private static void tracel$burn(
        ServerLevel level,
        BlockPos at,
        BlockState state,
        AbstractFurnaceBlockEntity furnace,
        CallbackInfo info
    ) {
        CargoWatch.fuelled(level, at);
    }

    @Inject(method = "serverTick", at = @At(value = "INVOKE", target = BURN))
    private static void tracel$cook(
        ServerLevel level,
        BlockPos at,
        BlockState state,
        AbstractFurnaceBlockEntity furnace,
        CallbackInfo info
    ) {
        CargoWatch.cooked(level, at);
    }
}
