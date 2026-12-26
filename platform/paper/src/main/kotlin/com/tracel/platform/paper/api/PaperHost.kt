package com.tracel.platform.paper.api

import com.tracel.platform.common.api.ApiHost
import com.tracel.platform.common.api.ApiUser
import org.bukkit.plugin.Plugin

/**
 * The plugins of this server. [tracel] answers for what belongs to none of them.
 */
internal class PaperHost(private val tracel: Plugin) : ApiHost {
    private class User(private val plugin: Plugin) : ApiUser {
        override val name: String get() = plugin.name
        override val isEnabled: Boolean get() = plugin.isEnabled

        override fun owns(type: Class<*>): Boolean = type.classLoader === plugin.javaClass.classLoader
    }

    override fun user(plugin: Any): ApiUser? = (plugin as? Plugin)?.let(::User)

    override fun ownerOf(addon: Any): ApiUser {
        val loader = addon.javaClass.classLoader
        return User(tracel.server.pluginManager.plugins.firstOrNull { it.javaClass.classLoader === loader } ?: tracel)
    }

    override fun isEnabled(name: String): Boolean = tracel.server.pluginManager.isPluginEnabled(name)
}
