package com.tracel.platform.game.server

import net.minecraft.core.Registry
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier

/**
 * What people type for the things of the game. Only those of other mods keep their namespace.
 */
public object GameNames {
    public val items: List<String> by lazy { of(BuiltInRegistries.ITEM) }
    public val blocks: List<String> by lazy { of(BuiltInRegistries.BLOCK) }
    public val entities: List<String> by lazy { of(BuiltInRegistries.ENTITY_TYPE) }

    private fun of(registry: Registry<*>): List<String> =
        registry.keySet().map { if (it.namespace == Identifier.DEFAULT_NAMESPACE) it.path else it.toString() }
}
