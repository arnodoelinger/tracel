package com.tracel.platform.fabric.mixin.access;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(PlayerList.class)
public interface PlayerListAccess {
    @Invoker("save")
    void tracel$save(ServerPlayer player);
}
