package com.tracel.platform.fabric.mixin.command;

import com.mojang.brigadier.tree.RootCommandNode;
import com.tracel.platform.fabric.command.CommandWatch;
//? if >=26.4 {
import net.minecraft.commands.SuggestionBox;
//?} else {
/*import net.minecraft.commands.Commands;
*///?}
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The commands a client is told of.
 */
//? if >=26.4 {
@Mixin(SuggestionBox.class)
//?} else {
/*@Mixin(Commands.class)
*///?}
abstract class CommandsMixin {
    @ModifyArg(
        //? if >=26.4 {
        method = "toPacket",
        //?} else {
        /*method = "sendCommands",
        *///?}
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket;<init>(Lcom/mojang/brigadier/tree/RootCommandNode;Lnet/minecraft/network/protocol/game/ClientboundCommandsPacket$NodeInspector;)V"
        ),
        index = 0
    )
    private RootCommandNode<?> tracel$sent(RootCommandNode<?> root) {
        return CommandWatch.sent(root);
    }
}
