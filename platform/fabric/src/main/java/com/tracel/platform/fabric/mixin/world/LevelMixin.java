package com.tracel.platform.fabric.mixin.world;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Inject;
import net.minecraft.world.level.block.state.BlockState;
import com.tracel.platform.fabric.capture.RollbackWatch;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tracel.platform.fabric.capture.Act;
import com.tracel.platform.fabric.capture.Acting;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * What a world does to blocks by itself.
 */
@Mixin(Level.class)
abstract class LevelMixin {
    @WrapMethod(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z")
    private boolean tracel$destroy(BlockPos at, boolean drop, @Nullable Entity by, int limit, Operation<Boolean> original) {
        if (!((Object) this instanceof ServerLevel)) return original.call(at, drop, by, limit);
        return Acting.during(new Act.Destroying(at.immutable()), () -> original.call(at, drop, by, limit));
    }

    @Inject(
        method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z",
        at = @At("HEAD"),
        cancellable = true
    )
    private void tracel$keep(BlockPos at, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> info) {
        if (RollbackWatch.keeps((Level) (Object) this, at)) info.setReturnValue(false);
    }

    @WrapOperation(
        method = "tickBlockEntities",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V")
    )
    private void tracel$tile(TickingBlockEntity tile, Operation<Void> original) {
        Acting.run(Act.TileTurn.INSTANCE, () -> original.call(tile));
    }
}
