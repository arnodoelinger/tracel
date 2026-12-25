package com.tracel.platform.fabric.mixin.item;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Blocks somebody puts down.
 */
@Mixin(BlockItem.class)
abstract class BlockItemMixin {
    @WrapOperation(
        method = "place",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;consume(ILnet/minecraft/world/entity/LivingEntity;)V")
    )
    private void tracel$place(ItemStack stack, int count, @Nullable LivingEntity player, Operation<Void> original, @Local BlockPos at) {
        CargoWatch.placed(player, stack, at);
        original.call(stack, count, player);
    }
}
