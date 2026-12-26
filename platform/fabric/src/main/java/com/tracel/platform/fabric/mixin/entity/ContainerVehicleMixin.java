package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.boat.AbstractChestBoat;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecartContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Boats and carts with a chest: it empties before they are gone.
 */
@Mixin({AbstractChestBoat.class, AbstractMinecartContainer.class})
abstract class ContainerVehicleMixin {
    @Inject(method = "remove", at = @At("HEAD"))
    private void tracel$break(Entity.RemovalReason reason, CallbackInfo info) {
        if (reason.shouldDestroy()) GroundWatch.broken((Entity) (Object) this);
    }
}
