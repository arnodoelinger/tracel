package com.tracel.platform.mod.capture.entity

import com.tracel.platform.mod.capture.Acting
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.LevelWriter
import net.minecraft.world.level.ServerLevelAccessor

private val WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE)

// What anybody goes through to put a mob into the world
private val DOORS = setOf(ServerLevel::class.java, ServerLevelAccessor::class.java, LevelWriter::class.java, EntityType::class.java)

// What only passes the call on
private val BETWEEN = listOf("com.tracel.", "com.llamalad7.", "java.", "jdk.", "com.mojang.", "net.fabricmc.", "net.neoforged.")

/**
 * Whether another mod is putting a mob into the world now, and not the game: whoever called for it is not of the game.
 */
@Suppress("TYPE_MISMATCH_BASED_ON_JAVA_ANNOTATIONS")
internal fun isOfAnotherMod(): Boolean = Acting.acts.none() && WALKER.walk { frames ->
    frames.map { it.declaringClass }
        .filter { type -> type !in DOORS && BETWEEN.none(type.name::startsWith) }
        .findFirst()
        .map { !it.name.startsWith("net.minecraft.") }
        .orElse(false)
}
