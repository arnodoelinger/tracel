package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tracel.platform.fabric.capture.GroundWatch;
import com.tracel.platform.fabric.capture.HandWatch;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Experience, and what it mends.
 */
@Mixin(ExperienceOrb.class)
abstract class ExperienceOrbMixin {
    @WrapMethod(method = "playerTouch")
    private void tracel$touch(Player player, Operation<Void> original) {
        GroundWatch.touching(self(), () -> original.call(player));
    }

    @Inject(
        method = "playerTouch",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;take(Lnet/minecraft/world/entity/Entity;I)V")
    )
    private void tracel$pick(Player player, CallbackInfo info) {
        GroundWatch.picked(self(), player);
    }

    @WrapMethod(method = "merge(Lnet/minecraft/world/entity/ExperienceOrb;)V")
    private void tracel$merge(ExperienceOrb from, Operation<Void> original) {
        GroundWatch.merging(self(), from, () -> original.call(from));
    }

    @WrapOperation(
        method = "repairPlayerItems",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;setDamageValue(I)V")
    )
    private void tracel$mend(ItemStack item, int damage, Operation<Void> original, ServerPlayer player, int amount) {
        HandWatch.worn(player, item, damage);
        original.call(item, damage);
    }

    private ExperienceOrb self() {
        return (ExperienceOrb) (Object) this;
    }
}
