package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.inventory.AbstractMountInventoryMenu;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractMountInventoryMenu.class)
public interface MountMenuAccess {
    @Accessor("mount")
    LivingEntity tracel$mount();
}
