package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Cats, dogs and parrots that find an owner, sit down or get up.
 */
@Mixin(TamableAnimal.class)
abstract class TamableAnimalMixin {
    @Inject(method = "tame", at = @At("HEAD"))
    private void tracel$tame(Player player, CallbackInfo info) {
        EntityWatch.taming(player, (TamableAnimal) (Object) this);
    }

    @Inject(method = "setOrderedToSit", at = @At("HEAD"))
    private void tracel$sit(boolean sits, CallbackInfo info) {
        TamableAnimal animal = (TamableAnimal) (Object) this;
        if (animal.isOrderedToSit() != sits) EntityWatch.changing(animal);
    }
}
