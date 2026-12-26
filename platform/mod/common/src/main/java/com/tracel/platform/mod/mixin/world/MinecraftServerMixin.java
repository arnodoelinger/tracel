package com.tracel.platform.mod.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.mod.capture.BlockWatch;
import com.tracel.platform.mod.server.ModTicks;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;

import java.util.function.BooleanSupplier;

/**
 * Every tick, also those of an empty server that has paused: work of ours may still be waiting for one.
 */
@Mixin(MinecraftServer.class)
abstract class MinecraftServerMixin {
    @WrapMethod(method = "tickServer")
    private void tracel$tick(BooleanSupplier haveTime, Operation<Void> original) {
        long started = System.nanoTime();
        ModTicks.started();
        try {
            original.call(haveTime);
        } finally {
            BlockWatch.ticked();
            ModTicks.ended(System.nanoTime() - started);
        }
    }
}
