package com.tracel.platform.mod.mixin.world;

import com.tracel.platform.mod.watch.ActorWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.raid.Raid;
import net.minecraft.world.entity.raid.Raids;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Raids that somebody brings upon a village.
 */
@Mixin(Raids.class)
abstract class RaidsMixin {
    @Inject(method = "createOrExtendRaid", at = @At("RETURN"))
    private void tracel$raid(ServerPlayer player, BlockPos at, CallbackInfoReturnable<@Nullable Raid> info) {
        Raid raid = info.getReturnValue();
        // A second omen only makes a raid worse
        if (raid != null && !raid.isStarted()) ActorWatch.raided(player, raid.getCenter());
    }
}
