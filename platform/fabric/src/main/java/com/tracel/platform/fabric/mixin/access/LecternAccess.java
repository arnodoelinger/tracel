package com.tracel.platform.fabric.mixin.access;

import net.minecraft.world.level.block.entity.LecternBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(LecternBlockEntity.class)
public interface LecternAccess {
    @Invoker("setPage")
    void tracel$page(int page);
}
