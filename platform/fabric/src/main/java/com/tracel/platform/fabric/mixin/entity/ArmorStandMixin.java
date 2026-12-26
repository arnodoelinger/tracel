package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.ActorWatch;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * What stands wear.
 */
@Mixin(ArmorStand.class)
abstract class ArmorStandMixin {
    @WrapMethod(method = "swapItem")
    private boolean tracel$dress(Player player, EquipmentSlot slot, ItemStack held, InteractionHand hand, Operation<Boolean> original) {
        return ActorWatch.dressing(player, (ArmorStand) (Object) this, slot, held, () -> original.call(player, slot, held, hand));
    }

    @Inject(method = {"brokenByPlayer", "brokenByAnything"}, at = @At("HEAD"))
    private void tracel$break(ServerLevel level, DamageSource source, CallbackInfo info) {
        GroundWatch.broken((ArmorStand) (Object) this);
    }
}
