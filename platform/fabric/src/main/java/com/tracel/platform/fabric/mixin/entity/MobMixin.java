package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tracel.platform.fabric.capture.Act;
import com.tracel.platform.fabric.capture.Acting;
import com.tracel.platform.fabric.capture.EntityWatch;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ConversionParams;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mobs on a leash, those that turn into others and those that pick things up.
 */
@Mixin(Mob.class)
abstract class MobMixin {
    @Inject(method = "setLeashData", at = @At("HEAD"))
    private void tracel$leash(Leashable.@Nullable LeashData leash, CallbackInfo info) {
        EntityWatch.changing((Mob) (Object) this);
    }

    @WrapMethod(method = "convertTo(Lnet/minecraft/world/entity/EntityType;Lnet/minecraft/world/entity/ConversionParams;Lnet/minecraft/world/entity/EntitySpawnReason;Lnet/minecraft/world/entity/ConversionParams$AfterConversion;)Lnet/minecraft/world/entity/Mob;")
    private <T extends Mob> @Nullable T tracel$turn(
        EntityType<T> type,
        ConversionParams params,
        EntitySpawnReason reason,
        ConversionParams.AfterConversion<T> after,
        Operation<T> original
    ) {
        return Acting.during(new Act.Turning((Mob) (Object) this), () -> original.call(type, params, reason, after));
    }

    @WrapOperation(
        method = "aiStep",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/Mob;pickUpItem(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/item/ItemEntity;)V"
        )
    )
    private void tracel$pick(Mob mob, ServerLevel level, ItemEntity item, Operation<Void> original) {
        GroundWatch.picking(item, mob, () -> original.call(mob, level, item));
    }
}
