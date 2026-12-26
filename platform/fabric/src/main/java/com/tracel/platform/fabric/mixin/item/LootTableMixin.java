package com.tracel.platform.fabric.mixin.item;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.world.Container;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Loot that fills a chest.
 */
@Mixin(LootTable.class)
abstract class LootTableMixin {
    @WrapMethod(method = "fill")
    private void tracel$fill(Container container, LootParams params, long seed, Operation<Void> original) {
        CargoWatch.looted(container, () -> original.call(container, params, seed));
    }
}
