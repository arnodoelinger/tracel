package com.tracel.platform.fabric.mixin.command;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.brigadier.ResultConsumer;
import com.mojang.brigadier.context.CommandContext;
import com.tracel.platform.fabric.capture.CommandItems;
import net.minecraft.commands.execution.tasks.ExecuteCommand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every single command, with its arguments.
 */
@Mixin(ExecuteCommand.class)
abstract class ExecuteCommandMixin {
    @WrapOperation(
        method = "execute(Lnet/minecraft/commands/ExecutionCommandSource;Lnet/minecraft/commands/execution/ExecutionContext;Lnet/minecraft/commands/execution/Frame;)V",
        at = @At(
            value = "INVOKE",
            target = "Lcom/mojang/brigadier/context/ContextChain;runExecutable(Lcom/mojang/brigadier/context/CommandContext;Ljava/lang/Object;Lcom/mojang/brigadier/ResultConsumer;Z)I"
        )
    )
    private int tracel$run(
        CommandContext<Object> command,
        Object source,
        ResultConsumer<Object> results,
        boolean forked,
        Operation<Integer> original
    ) {
        return CommandItems.running(command, source, () -> original.call(command, source, results, forked));
    }
}
