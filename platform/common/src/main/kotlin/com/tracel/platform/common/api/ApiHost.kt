package com.tracel.platform.common.api

/**
 * A plugin or mod that uses the API.
 */
public interface ApiUser {
    public val name: String
    public val isEnabled: Boolean

    /**
     * Whether [type] is part of it.
     */
    public fun owns(type: Class<*>): Boolean
}

/**
 * The plugins or mods of a server, as the API sees them.
 */
public interface ApiHost {
    /**
     * [plugin] as what the platform calls one, `null` if it is something else.
     */
    public fun user(plugin: Any): ApiUser?

    /**
     * Whoever brought [addon].
     */
    public fun ownerOf(addon: Any): ApiUser

    /**
     * Whether one called [name] is there and runs.
     */
    public fun isEnabled(name: String): Boolean
}
