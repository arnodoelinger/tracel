package com.tracel.platform.fabric.mixin.item;

import com.tracel.platform.fabric.capture.HandWatch;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.Consumer;

/**
 * Tools that wear out.
 */
@Mixin(ItemStack.class)
abstract class ItemStackMixin {
    @Inject(method = "applyDamage", at = @At("HEAD"))
    private void tracel$wear(int damage, @Nullable ServerPlayer player, Consumer<?> broken, CallbackInfo info) {
        HandWatch.worn(player, (ItemStack) (Object) this, damage);
    }
}
