package com.tracel.platform.fabric.mixin.command;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.world.level.BaseCommandBlock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Command blocks and carts.
 */
@Mixin(BaseCommandBlock.class)
abstract class BaseCommandBlockMixin {
    @WrapOperation(
        method = "performCommand",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/commands/Commands;performPrefixedCommand(Lnet/minecraft/commands/CommandSourceStack;Ljava/lang/String;)V"
        )
    )
    private void tracel$run(Commands commands, CommandSourceStack source, String command, Operation<Void> original) {
        BlockWatch.machine(source, () -> original.call(commands, source, command));
    }
}
