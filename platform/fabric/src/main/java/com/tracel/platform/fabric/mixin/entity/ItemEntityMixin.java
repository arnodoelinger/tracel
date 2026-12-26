package com.tracel.platform.fabric.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.tracel.platform.fabric.capture.GroundWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;

/**
 * What lies on the ground, until somebody or something takes it.
 */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin {
    private static final String MERGE =
        "merge(Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;" +
            "Lnet/minecraft/world/entity/item/ItemEntity;Lnet/minecraft/world/item/ItemStack;)V";

    @WrapMethod(method = "playerTouch")
    private void tracel$pick(Player player, Operation<Void> original) {
        GroundWatch.picking((ItemEntity) (Object) this, player, () -> original.call(player));
    }

    @WrapMethod(method = "hurtServer")
    private boolean tracel$hurt(ServerLevel level, DamageSource source, float damage, Operation<Boolean> original) {
        return GroundWatch.hurting((ItemEntity) (Object) this, () -> original.call(level, source, damage));
    }

    @WrapMethod(method = MERGE)
    private static void tracel$merge(ItemEntity into, ItemStack all, ItemEntity from, ItemStack more, Operation<Void> original) {
        GroundWatch.merging(into, from, () -> original.call(into, all, from, more));
    }
}
