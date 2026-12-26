package com.tracel.platform.fabric.mixin.block;

import com.tracel.platform.fabric.capture.RollbackWatch;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Potions that are done.
 */
@Mixin(BrewingStandBlockEntity.class)
abstract class BrewingStandBlockEntityMixin {
    @Inject(method = "serverTick", at = @At("HEAD"), cancellable = true)
    private static void tracel$hold(CallbackInfo info, @Local(argsOnly = true) BrewingStandBlockEntity stand) {
        if (RollbackWatch.frozen(stand.getLevel(), stand.getBlockPos())) info.cancel();
    }

    @Inject(
        method = "serverTick",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;shrink(I)V")
    )
    private static void tracel$burn(CallbackInfo info, @Local(argsOnly = true) BrewingStandBlockEntity stand) {
        CargoWatch.fuelled(stand.getLevel(), stand.getBlockPos());
    }

    //? if >=26.3 {
    @Inject(method = "doBrew", at = @At("HEAD"))
    private static void tracel$brew(ServerLevel level, BlockPos at, BrewingStandBlockEntity stand, CallbackInfo info) {
        CargoWatch.cooked(level, at);
    }
    //?} else {
    /*@Inject(method = "doBrew", at = @At("HEAD"))
    private static void tracel$brew(Level level, BlockPos at, NonNullList<ItemStack> items, CallbackInfo info) {
        CargoWatch.cooked(level, at);
    }
    *///?}
}
