package com.tracel.platform.fabric.mixin.block;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.BlockWatch;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.DispenserBlock;
import net.minecraft.world.level.block.DropperBlock;
import net.minecraft.world.level.block.entity.DispenserBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Dispensers and droppers going off.
 */
//? if >=26.4 {
@Mixin(DispenserBlock.class)
//?} else {
/*@Mixin({DispenserBlock.class, DropperBlock.class})
*///?}
abstract class DispenserBlockMixin {
    @WrapMethod(method = "dispenseFrom")
    private void tracel$dispense(ServerLevel level, BlockState state, BlockPos at, Operation<Void> original) {
        BlockWatch.dispensing(level, state, at, () -> original.call(level, state, at));
    }

    @WrapOperation(
        method = "dispenseFrom",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/DispenserBlockEntity;getItem(I)Lnet/minecraft/world/item/ItemStack;")
    )
    private ItemStack tracel$give(
        DispenserBlockEntity dispenser,
        int slot,
        Operation<ItemStack> original,
        @Local(argsOnly = true) ServerLevel level,
        @Local(argsOnly = true) BlockState state,
        @Local(argsOnly = true) BlockPos at
    ) {
        ItemStack stack = original.call(dispenser, slot);
        CargoWatch.dispensing(level, at, state, stack);
        return stack;
    }
}
