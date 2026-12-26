package com.tracel.platform.mod.mixin.access;

import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ExperienceOrb.class)
public interface OrbAccess {
    @Accessor("age")
    int tracel$age();
}
