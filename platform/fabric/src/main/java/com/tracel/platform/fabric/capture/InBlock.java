package com.tracel.platform.fabric.capture;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;

/**
 * A container that stands for a block without a block entity, such as a composter.
 */
public interface InBlock {
    LevelAccessor tracel$level();

    BlockPos tracel$at();
}
