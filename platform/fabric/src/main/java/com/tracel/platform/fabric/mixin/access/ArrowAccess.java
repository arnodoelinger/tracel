package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractArrow.class)
public interface ArrowAccess {
    @Invoker("isInGround")
    boolean tracel$isInGround();
}
