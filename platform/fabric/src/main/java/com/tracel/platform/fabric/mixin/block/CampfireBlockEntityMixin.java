package com.tracel.platform.fabric.mixin.block;

import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Food that is done over a fire.
 */
@Mixin(CampfireBlockEntity.class)
abstract class CampfireBlockEntityMixin {
    @Inject(
        method = "cookTick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/Containers;dropItemStack(Lnet/minecraft/world/level/Level;DDDLnet/minecraft/world/item/ItemStack;)V"
        )
    )
    private static void tracel$cook(CallbackInfo info, @Local(argsOnly = true) ServerLevel level, @Local(argsOnly = true) BlockPos at) {
        CargoWatch.cooked(level, at);
    }
}
