package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.entity.ExperienceOrb;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ExperienceOrb.class)
public interface OrbAccess {
    @Accessor("age")
    int tracel$age();

    @Invoker("setValue")
    void tracel$value(int points);
}
