package com.tracel.platform.mod.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.mod.watch.Act;
import com.tracel.platform.mod.watch.Acting;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.portal.PortalShape;
import org.spongepowered.asm.mixin.Mixin;

/**
 * A portal lighting up.
 */
@Mixin(PortalShape.class)
abstract class PortalShapeMixin {
    @WrapMethod(method = "createPortalBlocks")
    private void tracel$open(LevelAccessor level, Operation<Void> original) {
        Acting.run(Act.Opening.INSTANCE, () -> original.call(level));
    }
}
