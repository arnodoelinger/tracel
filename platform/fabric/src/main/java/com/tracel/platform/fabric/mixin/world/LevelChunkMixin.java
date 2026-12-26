package com.tracel.platform.fabric.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.capture.Act;
import com.tracel.platform.fabric.capture.Acting;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every block of a loaded world changes here, whoever changes it.
 */
@Mixin(LevelChunk.class)
abstract class LevelChunkMixin {
    private static final String SET =
        "Lnet/minecraft/world/level/chunk/LevelChunkSection;" +
            "setBlockState(IIILnet/minecraft/world/level/block/state/BlockState;)" +
            "Lnet/minecraft/world/level/block/state/BlockState;";

    @WrapOperation(method = "setBlockState", at = @At(value = "INVOKE", target = SET))
    private BlockState tracel$watch(
        LevelChunkSection section,
        int x,
        int y,
        int z,
        BlockState after,
        Operation<BlockState> original,
        @Local(argsOnly = true) BlockPos at
    ) {
        BlockState before = original.call(section, x, y, z, after);
        if (before != after) BlockWatch.changed((LevelChunk) (Object) this, at, before, after);
        return before;
    }

    @WrapMethod(method = "postProcessGeneration")
    private void tracel$settle(ServerLevel level, Operation<Void> original) {
        Acting.run(Act.Settling.INSTANCE, () -> original.call(level));
    }
}
