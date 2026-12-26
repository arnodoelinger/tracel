package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityReference;
import net.minecraft.world.entity.item.ItemEntity;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.UUID;

@Mixin(ItemEntity.class)
public interface ItemEntityAccess {
    @Accessor("thrower")
    @Nullable EntityReference<Entity> tracel$thrower();

    @Accessor("target")
    @Nullable UUID tracel$target();

    @Accessor("pickupDelay")
    int tracel$pickupDelay();
}
