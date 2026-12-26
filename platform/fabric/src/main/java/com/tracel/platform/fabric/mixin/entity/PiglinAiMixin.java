package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.piglin.PiglinAi;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;

/**
 * Piglins that trade gold for something else.
 */
@Mixin(PiglinAi.class)
abstract class PiglinAiMixin {
    @WrapOperation(
        method = "stopHoldingOffHandItem",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/monster/piglin/PiglinAi;getBarterResponseItems(Lnet/minecraft/world/entity/monster/piglin/Piglin;)Ljava/util/List;"
        )
    )
    private static List<ItemStack> tracel$barter(Piglin piglin, Operation<List<ItemStack>> original, @Local ItemStack gold) {
        List<ItemStack> goods = original.call(piglin);
        GroundWatch.bartered(piglin, gold, goods);
        return goods;
    }
}
