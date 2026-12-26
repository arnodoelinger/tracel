package com.tracel.platform.mod.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.mod.capture.Act;
import com.tracel.platform.mod.capture.Acting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.portal.PortalForcer;
import org.spongepowered.asm.mixin.Mixin;

import java.util.Optional;

/**
 * The way out on the other side.
 */
@Mixin(PortalForcer.class)
abstract class PortalForcerMixin {
    @WrapMethod(method = "createPortal")
    private Optional<?> tracel$open(BlockPos origin, Direction.Axis axis, Operation<Optional<?>> original) {
        return Acting.during(Act.Opening.INSTANCE, () -> original.call(origin, axis));
    }
}
