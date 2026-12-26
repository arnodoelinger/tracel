package com.tracel.platform.mod.mixin.block;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.mod.watch.Act;
import com.tracel.platform.mod.watch.Acting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SpongeBlock;
import org.spongepowered.asm.mixin.Mixin;

/**
 * A sponge leaves the water of a running rollback alone.
 */
@Mixin(SpongeBlock.class)
abstract class SpongeBlockMixin {
    @WrapMethod(method = "tryAbsorbWater")
    private void tracel$drink(Level level, BlockPos at, Operation<Void> original) {
        Acting.run(Act.Drinking.INSTANCE, () -> original.call(level, at));
    }
}
