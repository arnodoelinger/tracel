package com.tracel.platform.fabric.mixin.container;

import com.tracel.platform.fabric.capture.InBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/**
 * What hoppers see of a composter.
 */
@Mixin(targets = {
    "net.minecraft.world.level.block.ComposterBlock$InputContainer",
    "net.minecraft.world.level.block.ComposterBlock$OutputContainer"
})
abstract class ComposterContainerMixin implements InBlock {
    @Shadow(remap = false)
    @Final
    private LevelAccessor level;

    @Shadow(remap = false)
    @Final
    private BlockPos pos;

    @Override
    public LevelAccessor tracel$level() {
        return level;
    }

    @Override
    public BlockPos tracel$at() {
        return pos;
    }
}
