package com.tracel.platform.fabric.mixin.container;

import com.tracel.platform.fabric.capture.CargoWatch;
import net.minecraft.core.BlockPos;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * What hoppers put into a composter.
 */
@Mixin(targets = "net.minecraft.world.level.block.ComposterBlock$InputContainer")
abstract class ComposterInputMixin extends SimpleContainer {
    @Shadow(remap = false)
    @Final
    private LevelAccessor level;

    @Shadow(remap = false)
    @Final
    private BlockPos pos;

    @Inject(
        method = "setChanged",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/ComposterBlock$InputContainer;removeItemNoUpdate(I)Lnet/minecraft/world/item/ItemStack;"
        )
    )
    private void tracel$compost(CallbackInfo info) {
        CargoWatch.composted(level, pos, getItem(0));
    }
}
