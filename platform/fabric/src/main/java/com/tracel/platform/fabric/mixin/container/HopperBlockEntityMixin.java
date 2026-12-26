package com.tracel.platform.fabric.mixin.container;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.CargoWatch;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Whatever goes from container to container, or off the ground into one.
 */
@Mixin(HopperBlockEntity.class)
abstract class HopperBlockEntityMixin {
    private static final String CONTAINER = "Lnet/minecraft/world/Container;";
    private static final String ITEM = "Lnet/minecraft/world/item/ItemStack;";

    @WrapMethod(method = "addItem(" + CONTAINER + "Lnet/minecraft/world/entity/item/ItemEntity;)Z")
    private static boolean tracel$suck(Container container, ItemEntity item, Operation<Boolean> original) {
        return GroundWatch.sucking(container, item, () -> original.call(container, item));
    }

    @WrapMethod(method = "addItem(" + CONTAINER + CONTAINER + ITEM + "Lnet/minecraft/core/Direction;)" + ITEM)
    private static ItemStack tracel$move(
        @Nullable Container from,
        Container into,
        ItemStack stack,
        @Nullable Direction side,
        Operation<ItemStack> original
    ) {
        return CargoWatch.moving(from, into, stack, () -> original.call(from, into, stack, side));
    }
}
