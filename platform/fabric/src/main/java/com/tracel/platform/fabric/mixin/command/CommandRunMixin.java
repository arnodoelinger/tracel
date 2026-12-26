package com.tracel.platform.fabric.mixin.command;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.execution.ExecutionContext;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.Consumer;

/**
 * Every command and function that runs, and on whose account.
 */
@Mixin(Commands.class)
abstract class CommandRunMixin {
    @WrapMethod(method = "executeCommandInContext")
    private static void tracel$run(CommandSourceStack source, Consumer<ExecutionContext<CommandSourceStack>> work, Operation<Void> original) {
        BlockWatch.commanding(source, () -> original.call(source, work));
    }
}
