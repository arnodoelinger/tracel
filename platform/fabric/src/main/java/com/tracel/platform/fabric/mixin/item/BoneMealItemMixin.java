package com.tracel.platform.fabric.mixin.item;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.Act;
import com.tracel.platform.fabric.capture.Acting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Bone meal, by a hand or by a dispenser.
 */
@Mixin(BoneMealItem.class)
abstract class BoneMealItemMixin {
    @WrapMethod(method = "growCrop")
    private static boolean tracel$grow(ItemStack item, Level level, BlockPos at, Operation<Boolean> original) {
        return Acting.during(Act.Growing.INSTANCE, () -> original.call(item, level, at));
    }

    @WrapMethod(method = "growWaterPlant")
    private static boolean tracel$growInWater(ItemStack item, Level level, BlockPos at, @Nullable Direction side, Operation<Boolean> original) {
        return Acting.during(Act.Growing.INSTANCE, () -> original.call(item, level, at, side));
    }
}
