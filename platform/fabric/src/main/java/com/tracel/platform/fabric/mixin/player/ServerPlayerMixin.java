package com.tracel.platform.fabric.mixin.player;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.ActorWatch;
import com.tracel.platform.fabric.capture.BlockWatch;
import com.tracel.platform.fabric.capture.HandWatch;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.portal.TeleportTransition;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.OptionalInt;

/**
 * A player living their life: they step on plates, open chests and travel.
 */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    @WrapMethod(method = "doTick")
    private void tracel$live(Operation<Void> original) {
        BlockWatch.moving(self(), original::call);
    }

    @WrapMethod(method = "teleport(Lnet/minecraft/world/level/portal/TeleportTransition;)Lnet/minecraft/server/level/ServerPlayer;")
    private @Nullable ServerPlayer tracel$travel(TeleportTransition where, Operation<ServerPlayer> original) {
        return ActorWatch.teleporting(self(), () -> original.call(where));
    }

    @WrapMethod(method = "openMenu")
    private OptionalInt tracel$show(@Nullable MenuProvider provider, Operation<OptionalInt> original) {
        return HandWatch.opening(provider, () -> original.call(provider));
    }

    @Inject(method = "initMenu", at = @At("HEAD"))
    private void tracel$open(AbstractContainerMenu menu, CallbackInfo info) {
        ActorWatch.opened(self());
        HandWatch.opened(self(), menu);
    }

    @Inject(method = "doCloseContainer", at = @At("HEAD"))
    private void tracel$close(CallbackInfo info) {
        ActorWatch.closed(self());
        HandWatch.closing(self());
    }

    private ServerPlayer self() {
        return (ServerPlayer) (Object) this;
    }
}
