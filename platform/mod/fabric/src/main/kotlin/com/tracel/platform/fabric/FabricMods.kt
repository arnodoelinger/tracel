package com.tracel.platform.fabric

import com.tracel.platform.common.api.ApiHost
import com.tracel.platform.common.api.ApiUser
import net.fabricmc.loader.api.FabricLoader
import net.fabricmc.loader.api.ModContainer

/**
 * The mods of this server. `Tracel` itself answers for what belongs to none of them.
 */
internal object FabricMods : ApiHost {
    private val mods = FabricLoader.getInstance()

    private class User(private val mod: ModContainer) : ApiUser {
        override val name: String get() = mod.metadata.id
        override val isEnabled: Boolean get() = true

        override fun owns(type: Class<*>): Boolean = mod.findPath("${type.name.replace('.', '/')}.class").isPresent
    }

    override fun user(plugin: Any): ApiUser? = (plugin as? String)?.let { mods.getModContainer(it).orElse(null) }?.let(::User)

    override fun ownerOf(addon: Any): ApiUser =
        mods.allMods.map(::User).firstOrNull { it.owns(addon.javaClass) }
            ?: User(mods.getModContainer("tracel").orElseThrow())

    override fun isEnabled(name: String): Boolean = mods.isModLoaded(name)
}
