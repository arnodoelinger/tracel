package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.BlockAttachedEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.entity.vehicle.minecart.MinecartTNT;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Things that break when hit.
 */
@Mixin({ArmorStand.class, BlockAttachedEntity.class, EndCrystal.class, ItemFrame.class, MinecartTNT.class, VehicleEntity.class})
public abstract class BreakableMixin {
    @Inject(method = "hurtServer", at = @At("HEAD"))
    private void tracel$strike(ServerLevel level, DamageSource source, float damage, CallbackInfoReturnable<Boolean> info) {
        EntityWatch.struck((Entity) (Object) this, source, damage);
    }
}
