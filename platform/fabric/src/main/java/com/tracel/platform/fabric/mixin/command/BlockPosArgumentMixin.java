package com.tracel.platform.fabric.mixin.command;

import com.mojang.brigadier.context.CommandContext;
import com.tracel.platform.fabric.capture.CommandItems;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Which block a command is about.
 */
@Mixin(BlockPosArgument.class)
abstract class BlockPosArgumentMixin {
    @Inject(
        method = "getLoadedBlockPos(Lcom/mojang/brigadier/context/CommandContext;Lnet/minecraft/server/level/ServerLevel;Ljava/lang/String;)Lnet/minecraft/core/BlockPos;",
        at = @At("RETURN")
    )
    private static void tracel$name(
        CommandContext<CommandSourceStack> command,
        ServerLevel level,
        String name,
        CallbackInfoReturnable<BlockPos> info
    ) {
        CommandItems.names(level, info.getReturnValue());
    }
}
