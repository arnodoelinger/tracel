package com.tracel.platform.fabric.mixin.player;

import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundAttackPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import com.tracel.platform.fabric.capture.RollbackWatch;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.suggestion.Suggestions;
import com.tracel.platform.fabric.capture.ActorWatch;
import com.tracel.platform.fabric.capture.BlockWatch;
import com.tracel.platform.fabric.capture.HandWatch;
import com.tracel.platform.fabric.command.CommandWatch;
import net.minecraft.network.chat.LastSeenMessages;
import net.minecraft.network.protocol.game.ServerboundChatCommandSignedPacket;
import net.minecraft.network.protocol.game.ServerboundCommandSuggestionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundSetBeaconPacket;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.FilteredText;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * What a player types, and what they do in menus.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
    @Shadow
    public ServerPlayer player;

    @WrapOperation(
        method = "handleCustomCommandSuggestions",
        at = @At(
            value = "INVOKE",
            target = "Ljava/util/concurrent/CompletableFuture;thenAccept(Ljava/util/function/Consumer;)Ljava/util/concurrent/CompletableFuture;"
        )
    )
    private CompletableFuture<Void> tracel$suggest(
        CompletableFuture<Suggestions> found,
        Consumer<Suggestions> answer,
        Operation<CompletableFuture<Void>> original,
        ServerboundCommandSuggestionPacket packet
    ) {
        //? if >=26.3 {
        String typed = packet.command();
        //?} else {
        /*String typed = packet.getCommand();
        *///?}
        return original.call(found.thenCompose(all -> CommandWatch.suggested(player, typed, all)), answer);
    }

    @Inject(method = "performUnsignedChatCommand", at = @At("HEAD"), cancellable = true)
    private void tracel$run(String command, CallbackInfo info) {
        ActorWatch.typed(player, command);
        if (CommandWatch.refused(player, command)) info.cancel();
    }

    @WrapMethod(method = "updateSignText")
    private void tracel$sign(ServerboundSignUpdatePacket packet, List<FilteredText> lines, Operation<Void> original) {
        //? if >=26.3 {
        BlockWatch.signing(player, packet.pos(), () -> original.call(packet, lines));
        //?} else {
        /*BlockWatch.signing(player, packet.getPos(), () -> original.call(packet, lines));
        *///?}
    }

    @WrapMethod(method = "handleMovePlayer")
    private void tracel$walk(ServerboundMovePlayerPacket packet, Operation<Void> original) {
        BlockWatch.moving(player, () -> original.call(packet));
    }

    @WrapMethod(method = "handleMoveVehicle")
    private void tracel$drive(ServerboundMoveVehiclePacket packet, Operation<Void> original) {
        BlockWatch.moving(player, () -> original.call(packet));
    }

    @Inject(method = "performSignedChatCommand", at = @At("HEAD"))
    private void tracel$runSigned(ServerboundChatCommandSignedPacket packet, LastSeenMessages seen, CallbackInfo info) {
        ActorWatch.typed(player, packet.command());
    }

    @WrapMethod(method = "handleSetBeaconPacket")
    private void tracel$beacon(ServerboundSetBeaconPacket packet, Operation<Void> original) {
        ActorWatch.beacon(player, () -> original.call(packet));
    }

    @WrapOperation(
        method = "handleContainerButtonClick",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/inventory/AbstractContainerMenu;clickMenuButton(Lnet/minecraft/world/entity/player/Player;I)Z"
        )
    )
    private boolean tracel$push(AbstractContainerMenu menu, Player who, int button, Operation<Boolean> original) {
        return HandWatch.pushing(who, menu, () -> original.call(menu, who, button));
    }

    @Inject(method = {"handleSetCreativeModeSlot", "updateBookContents", "signBook"}, at = @At("RETURN"))
    private void tracel$take(CallbackInfo info) {
        HandWatch.changed(player);
    }

    @Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
    private void tracel$click(ServerboundContainerClickPacket packet, CallbackInfo info) {
        if (RollbackWatch.refusesClick(player)) info.cancel();
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void tracel$key(ServerboundPlayerActionPacket packet, CallbackInfo info) {
        if (RollbackWatch.refusesKey(player, packet.getAction(), packet.getSequence())) info.cancel();
    }

    @Inject(method = "handleUseItemOn", at = @At("HEAD"), cancellable = true)
    private void tracel$useOn(ServerboundUseItemOnPacket packet, CallbackInfo info) {
        //? if >=26.3 {
        if (RollbackWatch.refusesTouch(player, packet.sequence())) info.cancel();
        //?} else {
        /*if (RollbackWatch.refusesTouch(player, packet.getSequence())) info.cancel();
        *///?}
    }

    @Inject(method = "handleUseItem", at = @At("HEAD"), cancellable = true)
    private void tracel$use(ServerboundUseItemPacket packet, CallbackInfo info) {
        //? if >=26.3 {
        if (RollbackWatch.refusesTouch(player, packet.sequence())) info.cancel();
        //?} else {
        /*if (RollbackWatch.refusesTouch(player, packet.getSequence())) info.cancel();
        *///?}
    }

    @Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
    private void tracel$interact(ServerboundInteractPacket packet, CallbackInfo info) {
        if (RollbackWatch.refusesTouch(player, 0)) info.cancel();
    }

    @Inject(method = "handleAttack", at = @At("HEAD"), cancellable = true)
    private void tracel$attack(ServerboundAttackPacket packet, CallbackInfo info) {
        if (RollbackWatch.refusesTouch(player, 0)) info.cancel();
    }

    @Inject(method = "handleSetCarriedItem", at = @At("HEAD"), cancellable = true)
    private void tracel$wheel(ServerboundSetCarriedItemPacket packet, CallbackInfo info) {
        if (RollbackWatch.refusesWheel(player, packet.getSlot())) info.cancel();
    }
}
