package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.animal.equine.AbstractHorse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(AbstractHorse.class)
public interface HorseAccess {
    @Accessor("inventory")
    SimpleContainer tracel$inventory();

    @Invoker("createInventory")
    void tracel$refit();
}
