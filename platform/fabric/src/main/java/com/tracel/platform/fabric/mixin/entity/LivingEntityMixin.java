package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.EntityWatch;
import com.tracel.platform.fabric.capture.GroundWatch;
import com.tracel.platform.fabric.capture.HandWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mobs that get hurt.
 */
@Mixin(LivingEntity.class)
abstract class LivingEntityMixin {
    @WrapOperation(
        method = "actuallyHurt",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;setHealth(F)V")
    )
    private void tracel$hurt(LivingEntity entity, float health, Operation<Void> original, @Local(argsOnly = true) DamageSource source) {
        EntityWatch.hurt(entity, source, health);
        original.call(entity, health);
    }

    @WrapMethod(method = "dropAllDeathLoot")
    private void tracel$die(ServerLevel level, DamageSource source, Operation<Void> original) {
        GroundWatch.dying((LivingEntity) (Object) this, () -> original.call(level, source));
    }

    @Inject(method = "take", at = @At("HEAD"))
    private void tracel$take(Entity item, int count, CallbackInfo info) {
        GroundWatch.took(item, count);
    }

    @Inject(method = {"completeUsingItem", "releaseUsingItem"}, at = @At("RETURN"))
    private void tracel$use(CallbackInfo info) {
        HandWatch.changed((LivingEntity) (Object) this);
    }
}
