package com.tracel.platform.mod.mixin.player;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.mod.capture.EntityWatch;
import com.tracel.platform.mod.capture.HandWatch;
import com.tracel.platform.mod.command.InspectWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * What a player does to others, and what they take.
 */
@Mixin(Player.class)
abstract class PlayerMixin {
    @WrapOperation(
        method = "actuallyHurt",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;setHealth(F)V")
    )
    private void tracel$hurt(Player entity, float health, Operation<Void> original, @Local(argsOnly = true) DamageSource source) {
        EntityWatch.hurt(entity, source, health);
        original.call(entity, health);
    }

    @WrapMethod(method = "interactOn")
    private InteractionResult tracel$touch(Entity entity, InteractionHand hand, Vec3 where, Operation<InteractionResult> original) {
        if ((Object) this instanceof ServerPlayer player && InspectWatch.refuses(player, hand, entity)) return InteractionResult.FAIL;
        return EntityWatch.touching((Player) (Object) this, entity, hand, () -> original.call(entity, hand, where));
    }

    @WrapMethod(method = "attack")
    private void tracel$hit(Entity entity, Operation<Void> original) {
        if ((Object) this instanceof ServerPlayer player && InspectWatch.refuses(player, InteractionHand.MAIN_HAND, entity)) return;
        EntityWatch.hitting((Player) (Object) this, entity, () -> original.call(entity));
    }

    @Inject(
        method = "dropEquipment",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Inventory;dropAll()V")
    )
    private void tracel$drop(ServerLevel level, CallbackInfo info) {
        HandWatch.dropping((Player) (Object) this);
    }
}
