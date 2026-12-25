package com.tracel.platform.fabric.mixin.block;

import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.vault.VaultState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * What a vault gives.
 */
@Mixin(VaultState.class)
abstract class VaultStateMixin {
    //? if >=26.2 {
    @Inject(method = "ejectResultItem", at = @At("HEAD"))
    private static void tracel$reward(ServerLevel level, BlockPos at, ItemStack item, float progress, CallbackInfo info) {
        CargoWatch.rewarded(level, at, List.of(item));
    }
    //?} else {
    /*@Inject(method = "ejectResultItem", at = @At("HEAD"))
    private void tracel$reward(ServerLevel level, BlockPos at, ItemStack item, float progress, CallbackInfo info) {
        CargoWatch.rewarded(level, at, List.of(item));
    }
    *///?}
}
