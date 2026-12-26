package com.tracel.platform.fabric.mixin.block;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.CargoWatch;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.trialspawner.TrialSpawner;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * What a trial spawner gives.
 */
@Mixin(TrialSpawner.class)
abstract class TrialSpawnerMixin {
    @WrapOperation(
        method = "ejectReward",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/storage/loot/LootTable;getRandomItems(Lnet/minecraft/world/level/storage/loot/LootParams;)Lit/unimi/dsi/fastutil/objects/ObjectArrayList;"
        )
    )
    private ObjectArrayList<ItemStack> tracel$reward(
        LootTable table,
        LootParams params,
        Operation<ObjectArrayList<ItemStack>> original,
        @Local(argsOnly = true) ServerLevel level,
        @Local(argsOnly = true) BlockPos at
    ) {
        ObjectArrayList<ItemStack> loot = original.call(table, params);
        CargoWatch.rewarded(level, at, loot);
        return loot;
    }
}
