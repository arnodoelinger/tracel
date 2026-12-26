package com.tracel.platform.fabric.mixin.command;

import com.tracel.platform.fabric.capture.CommandItems;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Whom a command is about.
 */
@Mixin(EntitySelector.class)
abstract class EntitySelectorMixin {
    @Inject(method = {"findEntities(Lnet/minecraft/commands/CommandSourceStack;)Ljava/util/List;", "findPlayers"}, at = @At("RETURN"))
    private void tracel$name(CommandSourceStack source, CallbackInfoReturnable<List<? extends Entity>> info) {
        for (Entity entity : info.getReturnValue()) CommandItems.names(entity);
    }
}
