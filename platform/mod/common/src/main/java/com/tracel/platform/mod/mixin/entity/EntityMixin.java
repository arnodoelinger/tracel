package com.tracel.platform.mod.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.mod.watch.EntityWatch;
import com.tracel.platform.mod.watch.GroundWatch;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Entities that go, take a seat or get a name.
 */
@Mixin(Entity.class)
abstract class EntityMixin {
    @Inject(method = "setRemoved", at = @At("HEAD"))
    private void tracel$go(Entity.RemovalReason reason, CallbackInfo info) {
        EntityWatch.going(self(), reason);
    }

    @Inject(method = "setCustomName", at = @At("HEAD"))
    private void tracel$name(@Nullable Component name, CallbackInfo info) {
        EntityWatch.naming(self(), name);
    }

    @Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;ZZ)Z", at = @At("HEAD"))
    private void tracel$mount(CallbackInfoReturnable<Boolean> info) {
        EntityWatch.changing(self());
    }

    @Inject(method = "startRiding(Lnet/minecraft/world/entity/Entity;ZZ)Z", at = @At("RETURN"))
    private void tracel$mounted(Entity vehicle, boolean force, boolean emit, CallbackInfoReturnable<Boolean> info) {
        if (info.getReturnValueZ()) EntityWatch.mounted(self(), vehicle);
    }

    @Inject(method = "removeVehicle", at = @At("HEAD"))
    private void tracel$dismount(CallbackInfo info) {
        EntityWatch.dismounting(self());
    }

    @WrapMethod(
        method = "spawnAtLocation(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/entity/item/ItemEntity;"
    )
    private @Nullable ItemEntity tracel$drop(ServerLevel level, ItemStack item, Vec3 offset, Operation<ItemEntity> original) {
        return GroundWatch.dropping(self(), () -> original.call(level, item, offset));
    }

    private Entity self() {
        return (Entity) (Object) this;
    }
}
