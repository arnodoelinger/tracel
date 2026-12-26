package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

/**
 * What falls out of frames.
 */
@Mixin(HangingEntity.class)
abstract class HangingEntityMixin {
    @WrapMethod(method = "spawnAtLocation")
    private ItemEntity tracel$drop(ServerLevel level, ItemStack item, float offset, Operation<ItemEntity> original) {
        return GroundWatch.dropping((Entity) (Object) this, () -> original.call(level, item, offset));
    }
}
