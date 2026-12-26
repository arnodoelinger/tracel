package com.tracel.platform.neoforge

import com.tracel.platform.common.api.ApiHost
import com.tracel.platform.common.api.ApiUser
import net.neoforged.fml.ModList
import net.neoforged.neoforgespi.language.IModInfo

/**
 * The mods of this server. `Tracel` itself answers for what belongs to none of them.
 */
internal object NeoForgeMods : ApiHost {
    private val mods get() = ModList.get()

    private class User(private val mod: IModInfo) : ApiUser {
        override val name: String get() = mod.modId
        override val isEnabled: Boolean get() = true

        override fun owns(type: Class<*>): Boolean =
            mod.owningFile.file.contents.containsFile("${type.name.replace('.', '/')}.class")
    }

    override fun user(plugin: Any): ApiUser? = mods.mods.firstOrNull { it.modId == plugin }?.let(::User)

    override fun ownerOf(addon: Any): ApiUser =
        mods.mods.map(::User).firstOrNull { it.owns(addon.javaClass) } ?: checkNotNull(user("tracel"))

    override fun isEnabled(name: String): Boolean = mods.isLoaded(name)
}
