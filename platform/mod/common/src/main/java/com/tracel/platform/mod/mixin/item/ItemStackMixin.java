package com.tracel.platform.mod.mixin.item;

import com.tracel.platform.mod.capture.HandWatch;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * Tools that wear out.
 */
@Mixin(ItemStack.class)
abstract class ItemStackMixin {
    @Group(name = "wear", min = 1, max = 1)
    @Inject(
        method = "applyDamage(ILnet/minecraft/server/level/ServerPlayer;Ljava/util/function/Consumer;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;setDamageValue(I)V"),
        require = 0
    )
    private void tracel$wear(int damage, @Nullable ServerPlayer player, Consumer<?> broken, CallbackInfo info) {
        HandWatch.worn(player, (ItemStack) (Object) this, damage);
    }

    // On NeoForge the things of mobs wear out too
    @Group(name = "wear", min = 1, max = 1)
    @Inject(
        method = "applyDamage(ILnet/minecraft/world/entity/LivingEntity;Ljava/util/function/Consumer;)V",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;setDamageValue(I)V"),
        require = 0
    )
    private void tracel$wearOfAnybody(int damage, @Nullable LivingEntity owner, Consumer<?> broken, CallbackInfo info) {
        HandWatch.worn(owner instanceof ServerPlayer player ? player : null, (ItemStack) (Object) this, damage);
    }
}
