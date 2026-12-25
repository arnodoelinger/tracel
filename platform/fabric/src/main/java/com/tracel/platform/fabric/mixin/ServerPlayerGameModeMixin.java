package com.tracel.platform.fabric.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.BlockWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

import java.util.UUID;

/**
 * What a player does with their hands: until it is over, every block that changes
 * is their doing.
 */
@Mixin(ServerPlayerGameMode.class)
abstract class ServerPlayerGameModeMixin {
    @Shadow
    @Final
    protected ServerPlayer player;

    @WrapMethod(method = "destroyBlock")
    private boolean tracel$destroy(BlockPos at, Operation<Boolean> original) {
        UUID before = BlockWatch.begin(player.getUUID());
        try {
            return original.call(at);
        } finally {
            BlockWatch.end(before);
        }
    }

    @WrapMethod(method = "useItem")
    private InteractionResult tracel$use(
        ServerPlayer who,
        Level level,
        ItemStack item,
        InteractionHand hand,
        Operation<InteractionResult> original
    ) {
        UUID before = BlockWatch.begin(who.getUUID());
        try {
            return original.call(who, level, item, hand);
        } finally {
            BlockWatch.end(before);
        }
    }

    @WrapMethod(method = "useItemOn")
    private InteractionResult tracel$useOn(
        ServerPlayer who,
        Level level,
        ItemStack item,
        InteractionHand hand,
        BlockHitResult hit,
        Operation<InteractionResult> original
    ) {
        UUID before = BlockWatch.begin(who.getUUID());
        try {
            return original.call(who, level, item, hand, hit);
        } finally {
            BlockWatch.end(before);
        }
    }
}
