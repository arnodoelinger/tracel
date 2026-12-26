package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.ActorWatch;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Carts that get pushed.
 */
@Mixin(AbstractMinecart.class)
abstract class AbstractMinecartMixin {
    @Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"))
    private void tracel$push(Entity by, CallbackInfo info) {
        ActorWatch.pushed(by, (AbstractMinecart) (Object) this);
    }
}
