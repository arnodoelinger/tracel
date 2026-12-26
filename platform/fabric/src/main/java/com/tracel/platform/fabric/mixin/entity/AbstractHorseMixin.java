package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Horses that find an owner.
 */
@Mixin(AbstractHorse.class)
abstract class AbstractHorseMixin {
    @Inject(method = "tameWithName", at = @At("HEAD"))
    private void tracel$tame(Player player, CallbackInfoReturnable<Boolean> info) {
        EntityWatch.taming(player, (AbstractHorse) (Object) this);
    }
}
