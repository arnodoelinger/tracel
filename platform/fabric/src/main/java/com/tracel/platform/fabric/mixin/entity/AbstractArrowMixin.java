package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Arrows and tridents somebody picks up again.
 */
@Mixin(AbstractArrow.class)
abstract class AbstractArrowMixin {
    @WrapMethod(method = "playerTouch")
    private void tracel$touch(Player player, Operation<Void> original) {
        GroundWatch.taking((AbstractArrow) (Object) this, () -> original.call(player));
    }

    @Inject(
        method = "playerTouch",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;take(Lnet/minecraft/world/entity/Entity;I)V")
    )
    private void tracel$pick(Player player, CallbackInfo info) {
        GroundWatch.picked((AbstractArrow) (Object) this, player);
    }
}
