package com.tracel.platform.fabric.mixin.command;

import com.tracel.platform.fabric.capture.EntityWatch;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.commands.data.EntityDataAccessor;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The data command on an entity.
 */
@Mixin(EntityDataAccessor.class)
abstract class EntityDataAccessorMixin {
    @Shadow
    @Final
    private Entity entity;

    @Inject(method = "setData", at = @At("HEAD"))
    private void tracel$write(CompoundTag tag, CallbackInfo info) {
        EntityWatch.rewriting(entity);
    }
}
