package com.tracel.platform.fabric.mixin.access;

import java.util.UUID;
import net.minecraft.world.entity.monster.zombie.ZombieVillager;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * Who is healing them.
 */
@Mixin(ZombieVillager.class)
public interface ZombieVillagerAccess {
    @Accessor("conversionStarter")
    @Nullable UUID tracel$healer();
}
