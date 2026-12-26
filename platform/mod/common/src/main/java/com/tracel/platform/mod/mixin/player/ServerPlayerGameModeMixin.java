package com.tracel.platform.mod.mixin.player;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.tracel.platform.mod.capture.Act;
import com.tracel.platform.mod.capture.Acting;
import com.tracel.platform.mod.capture.ActorWatch;
import com.tracel.platform.mod.capture.BlockWatch;
import com.tracel.platform.mod.capture.CargoWatch;
import com.tracel.platform.mod.capture.HandWatch;
import com.tracel.platform.mod.command.InspectWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * What a player does with their hands: until it is over, every block that changes is their doing.
 */
@Mixin(ServerPlayerGameMode.class)
abstract class ServerPlayerGameModeMixin {
    @Shadow
    @Final
    protected ServerPlayer player;

    @WrapMethod(method = "destroyBlock")
    private boolean tracel$destroy(BlockPos at, Operation<Boolean> original) {
        if (InspectWatch.refuses(player)) return false;
        return Acting.during(new Act.Breaking(player, at), () -> original.call(at));
    }

    @WrapOperation(
        method = "destroyBlock",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/Block;playerWillDestroy(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/level/block/state/BlockState;"
        )
    )
    private BlockState tracel$break(Block block, Level level, BlockPos at, BlockState state, Player who, Operation<BlockState> original) {
        CargoWatch.breaking(player, at);
        return original.call(block, level, at, state, who);
    }

    @WrapMethod(method = "handleBlockBreakAction")
    private void tracel$hit(
        BlockPos at,
        ServerboundPlayerActionPacket.Action action,
        Direction side,
        int maxY,
        int sequence,
        Operation<Void> original
    ) {
        boolean starts = action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;
        if (starts && InspectWatch.refusesHit(player, at)) return;
        BlockWatch.using(player, ItemStack.EMPTY, at, () -> original.call(at, action, side, maxY, sequence));
    }

    @WrapMethod(method = "useItem")
    private InteractionResult tracel$use(
        ServerPlayer who,
        Level level,
        ItemStack item,
        InteractionHand hand,
        Operation<InteractionResult> original
    ) {
        if (InspectWatch.refuses(who)) return InteractionResult.FAIL;
        InteractionResult result =
            Acting.during(new Act.Using(who, item.copy(), null, null), () -> original.call(who, level, item, hand));
        HandWatch.changed(who);
        return result;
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
        BlockPos at = hit.getBlockPos();
        if (InspectWatch.refuses(who, hand, at)) return InteractionResult.FAIL;
        ActorWatch.clicked(who, hand, at);
        return BlockWatch.using(who, item, at, () -> CargoWatch.using(who, at, () -> original.call(who, level, item, hand, hit)));
    }

    @Inject(method = "changeGameModeForPlayer", at = @At("RETURN"))
    private void tracel$mode(GameType mode, CallbackInfoReturnable<Boolean> info) {
        if (!info.getReturnValueZ()) return;
        ActorWatch.mode(player);
        HandWatch.anew(player);
    }
}
