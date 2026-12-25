package com.tracel.platform.fabric.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.Act;
import com.tracel.platform.fabric.capture.Acting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.feature.EndPlatformFeature;
import org.spongepowered.asm.mixin.Mixin;

/**
 * The platform everybody lands on in the End.
 */
@Mixin(EndPlatformFeature.class)
abstract class EndPlatformFeatureMixin {
    @WrapMethod(method = "createEndPlatform")
    private static void tracel$open(ServerLevelAccessor level, BlockPos at, boolean drop, Operation<Void> original) {
        Acting.run(Act.Opening.INSTANCE, () -> original.call(level, at, drop));
    }
}
