package com.tracel.platform.fabric.mixin.item;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.ActorWatch;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.consume_effects.TeleportRandomlyConsumeEffect;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Chorus fruit.
 */
@Mixin(TeleportRandomlyConsumeEffect.class)
public abstract class TeleportRandomlyConsumeEffectMixin {
    @WrapMethod(method = "apply")
    private boolean tracel$jump(Level level, ItemStack eaten, LivingEntity eater, Operation<Boolean> original) {
        return ActorWatch.jumping(eater, () -> original.call(level, eaten, eater));
    }
}
