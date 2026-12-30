package com.tracel.api.access

/**
 * What a plugin may do beyond reading. Every plugin holds every grant until
 * the admin narrows it in `config.toml`:
 *
 * Example:
 * ```
 * [api]
 * grants = { Arena = ["attribute"], Shop = [] }
 * ```
 *
 * There `Arena` may only write, and `Shop` may only read. A plugin cannot widen
 * its own list.
 *
 * @property configName what it is called in the config.
 *
 * @since 1.0.x
 */
public enum class Grant(public val configName: String) {
    /**
     * Roll back, preview and undo, and borrow an area while doing it.
     */
    ROLLBACK("rollback"),

    /**
     * Change blocks, give items and record events, in a player's name or
     * the plugin's own.
     */
    ATTRIBUTE("attribute"),

    /**
     * Change the world without it being logged at all.
     */
    QUIET("quiet"),

    /**
     * Purge and import history.
     *
     * It is not enough alone: `allow-destructive` must be on in `config.toml` as well.
     */
    ADMIN("admin");

    public companion object {
        /**
         * The grant called [name] in the config, in any case, or `null` when there is none.
         *
         * @param name a [configName].
         */
        @JvmStatic
        public fun named(name: String): Grant? = entries.firstOrNull { it.configName.equals(name.trim(), true) }
    }
}
