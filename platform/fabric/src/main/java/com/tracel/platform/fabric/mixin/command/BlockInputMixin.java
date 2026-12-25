package com.tracel.platform.fabric.mixin.command;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.commands.arguments.blocks.BlockInput;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;

/**
 * A command that writes only into what a block keeps.
 */
@Mixin(BlockInput.class)
abstract class BlockInputMixin {
    @WrapMethod(method = "place")
    private boolean tracel$place(ServerLevel level, BlockPos at, int flags, Operation<Boolean> original) {
        return BlockWatch.rewriting(level, at, () -> original.call(level, at, flags));
    }
}
