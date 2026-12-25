package com.tracel.platform.fabric.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Mixin;

import java.util.List;

/**
 * Who blew up, and what goes with it.
 */
@Mixin(ServerExplosion.class)
abstract class ServerExplosionMixin {
    @WrapMethod(method = "explode")
    private int tracel$explode(Operation<Integer> original) {
        return BlockWatch.exploding((ServerExplosion) (Object) this, original::call);
    }

    @WrapMethod(method = "interactWithBlocks")
    private void tracel$crater(List<BlockPos> blocks, Operation<Void> original) {
        BlockWatch.cratered((ServerExplosion) (Object) this, blocks);
        original.call(blocks);
    }
}
