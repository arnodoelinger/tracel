package com.tracel.platform.fabric.mixin.container;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.HandWatch;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Clicks in chests, grids and everything else with slots.
 */
@Mixin(AbstractContainerMenu.class)
abstract class ContainerMenuMixin {
    @WrapMethod(method = "clicked")
    private void tracel$click(int slot, int button, ContainerInput input, Player player, Operation<Void> original) {
        HandWatch.clicking(player, (AbstractContainerMenu) (Object) this, slot, input, () -> original.call(slot, button, input, player));
    }
}
