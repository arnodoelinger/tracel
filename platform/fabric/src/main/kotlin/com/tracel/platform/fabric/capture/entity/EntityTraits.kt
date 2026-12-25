package com.tracel.platform.fabric.capture.entity

import com.tracel.engine.model.world.entity.EntityTypeKey
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.world.entity.Display
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.Interaction
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.boss.enderdragon.EndCrystal
import net.minecraft.world.entity.decoration.ArmorStand
import net.minecraft.world.entity.decoration.BlockAttachedEntity
import net.minecraft.world.entity.item.PrimedTnt
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.arrow.AbstractArrow
import net.minecraft.world.entity.vehicle.VehicleEntity

/**
 * Whether this was put there by somebody and stays: a painting, a boat, a stand. Wildlife is not.
 */
internal val Entity.isScenery: Boolean
    get() = this is BlockAttachedEntity || this is ArmorStand || this is VehicleEntity || this is EndCrystal ||
            this is Display || this is Interaction || this is PrimedTnt ||
            this is AbstractArrow && pickup == AbstractArrow.Pickup.ALLOWED

/**
 * Whether history keeps how this looks. Players and items on the ground are not for it.
 */
internal val Entity.logsWorldShape: Boolean get() = this !is Player && (this is LivingEntity || isScenery)

/**
 * What the game calls this, with its namespace.
 */
internal val EntityType<*>.kind: EntityTypeKey get() = EntityTypeKey(BuiltInRegistries.ENTITY_TYPE.getKey(this).toString())

/**
 * What the game calls this. Only those of other mods keep their namespace.
 */
internal val EntityType<*>.id: String get() = kind.value.removePrefix("minecraft:")
