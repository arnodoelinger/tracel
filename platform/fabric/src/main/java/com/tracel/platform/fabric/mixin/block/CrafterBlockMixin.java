package com.tracel.platform.fabric.mixin.block;

import com.tracel.platform.fabric.capture.RollbackWatch;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.CrafterBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Crafters at work.
 */
@Mixin(CrafterBlock.class)
abstract class CrafterBlockMixin {
    @Inject(method = "dispenseFrom", at = @At("HEAD"), cancellable = true)
    private void tracel$hold(BlockState state, ServerLevel level, BlockPos at, CallbackInfo info) {
        if (RollbackWatch.frozen(level, at)) info.cancel();
    }

    @Inject(
        method = "dispenseFrom",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/CrafterBlock;dispenseItem(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/entity/CrafterBlockEntity;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/item/crafting/RecipeHolder;)V",
            ordinal = 0
        )
    )
    private void tracel$craft(BlockState state, ServerLevel level, BlockPos at, CallbackInfo info, @Local ItemStack product) {
        CargoWatch.crafted(level, at, state, product);
    }
}
