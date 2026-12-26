package com.tracel.platform.fabric.mixin.access;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(ServerPlayer.class)
public interface ShoulderAccess {
    @Invoker("setShoulderEntityLeft")
    void tracel$left(CompoundTag entity);

    @Invoker("setShoulderEntityRight")
    void tracel$right(CompoundTag entity);
}
