package com.tracel.platform.mod.mixin.block;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.mod.capture.Act;
import com.tracel.platform.mod.capture.Acting;
import net.minecraft.world.level.redstone.CollectingNeighborUpdater;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Blocks that answer to a change beside them.
 */
@Mixin(CollectingNeighborUpdater.class)
abstract class CollectingNeighborUpdaterMixin {
    @WrapMethod(method = "runUpdates")
    private void tracel$answer(Operation<Void> original) {
        Acting.run(Act.Answering.INSTANCE, original::call);
    }
}
