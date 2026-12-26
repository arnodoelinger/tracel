package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.inventory.ResultSlot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ResultSlot.class)
public interface ResultSlotAccess {
    @Accessor("craftSlots")
    CraftingContainer tracel$grid();
}
