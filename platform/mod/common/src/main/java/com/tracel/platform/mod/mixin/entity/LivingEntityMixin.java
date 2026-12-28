package com.tracel.platform.mod.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.mod.watch.EntityWatch;
import com.tracel.platform.mod.watch.GroundWatch;
import com.tracel.platform.mod.watch.HandWatch;
import com.tracel.platform.mod.watch.PlayerWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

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

    @Inject(method = "completeUsingItem", at = @At("RETURN"))
    private void tracel$eat(CallbackInfo info) {
        HandWatch.ate((LivingEntity) (Object) this);
    }

    @Inject(method = "checkTotemDeathProtection", at = @At("RETURN"))
    private void tracel$save(DamageSource source, CallbackInfoReturnable<Boolean> info) {
        if (info.getReturnValueZ()) HandWatch.saved((LivingEntity) (Object) this);
    }

    @Inject(method = "releaseUsingItem", at = @At("RETURN"))
    private void tracel$use(CallbackInfo info) {
        HandWatch.changed((LivingEntity) (Object) this);
    }

    @Inject(method = "startSleeping", at = @At("RETURN"))
    //? if >=26.3 {
    private void tracel$sleep(BlockPos bed, CallbackInfoReturnable<Boolean> info) {
        if (info.getReturnValueZ() && (Object) this instanceof ServerPlayer player) PlayerWatch.slept(player, bed);
    }
    //?} else {
    /*private void tracel$sleep(BlockPos bed, CallbackInfo info) {
        if ((Object) this instanceof ServerPlayer player) PlayerWatch.slept(player, bed);
    }
    *///?}
}
