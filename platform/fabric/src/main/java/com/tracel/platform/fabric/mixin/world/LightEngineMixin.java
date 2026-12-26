package com.tracel.platform.fabric.mixin.world;

import com.llamalad7.mixinextras.sugar.Local;
import com.tracel.platform.fabric.live.LightBatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The light of the world, asked about many blocks at once.
 */
@Mixin(ThreadedLevelLightEngine.class)
abstract class LightEngineMixin extends LevelLightEngine {
    private LightEngineMixin(LightChunkGetter chunks) {
        super(chunks, true, true);
    }

    @ModifyArg(method = "checkBlock", index = 3, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ThreadedLevelLightEngine;addTask(IILnet/minecraft/server/level/ThreadedLevelLightEngine$TaskType;Ljava/lang/Runnable;)V"))
    private Runnable tracel$batch(Runnable one, @Local(argsOnly = true) BlockPos at) {
        return at instanceof LightBatch batch ? () -> batch.each(it -> super.checkBlock(it)) : one;
    }
}
