package com.tracel.platform.fabric.mixin.command;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.commands.data.BlockDataAccessor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * The data command on a block.
 */
@Mixin(BlockDataAccessor.class)
abstract class BlockDataAccessorMixin {
    @Shadow
    @Final
    private BlockEntity entity;

    @Shadow
    @Final
    private BlockPos pos;

    @WrapMethod(method = "setData")
    private void tracel$write(CompoundTag tag, Operation<Void> original) {
        if (entity.getLevel() instanceof ServerLevel level) BlockWatch.rewriting(level, pos, () -> original.call(tag));
        else original.call(tag);
    }
}
