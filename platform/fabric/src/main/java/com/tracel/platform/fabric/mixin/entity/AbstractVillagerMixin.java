package com.tracel.platform.fabric.mixin.entity;

import com.tracel.platform.fabric.capture.ActorWatch;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.item.trading.MerchantOffer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Trades.
 */
@Mixin(AbstractVillager.class)
abstract class AbstractVillagerMixin {
    @Inject(method = "notifyTrade", at = @At("HEAD"))
    private void tracel$trade(MerchantOffer offer, CallbackInfo info) {
        ActorWatch.traded((AbstractVillager) (Object) this, offer);
    }
}
