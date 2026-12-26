package com.tracel.platform.mod.mixin.player;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.mod.capture.ActorWatch;
import com.tracel.platform.mod.capture.BlockWatch;
import com.tracel.platform.mod.capture.HandWatch;
import com.tracel.platform.mod.capture.PlayerWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.portal.TeleportTransition;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.OptionalInt;
import java.util.function.Consumer;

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

    @WrapMethod(method = "openMenu(Lnet/minecraft/world/MenuProvider;)Ljava/util/OptionalInt;")
    private OptionalInt tracel$show(@Nullable MenuProvider provider, Operation<OptionalInt> original) {
        return HandWatch.opening(provider, () -> original.call(provider));
    }

    // The one NeoForge has beside it, for the menus of other mods
    @WrapMethod(
        method = "openMenu(Lnet/minecraft/world/MenuProvider;Ljava/util/function/Consumer;)Ljava/util/OptionalInt;",
        require = 0
    )
    private OptionalInt tracel$showWith(@Nullable MenuProvider provider, Consumer<?> data, Operation<OptionalInt> original) {
        return HandWatch.opening(provider, () -> original.call(provider, data));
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

    @Inject(
        method = "die",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;setLastDeathLocation(Ljava/util/Optional;)V")
    )
    private void tracel$die(DamageSource source, CallbackInfo info) {
        PlayerWatch.died(self(), source);
    }

    @Inject(method = "triggerDimensionChangeTriggers", at = @At("TAIL"))
    private void tracel$arrive(ServerLevel from, CallbackInfo info) {
        PlayerWatch.travelled(self(), from);
    }

    private ServerPlayer self() {
        return (ServerPlayer) (Object) this;
    }
}
