package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.level.block.entity.BrewingStandBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BrewingStandBlockEntity.class)
public interface BrewingAccess {
    @Accessor("fuel")
    int tracel$fuel();

    @Accessor("fuel")
    void tracel$fuel(int charges);
}
