package com.tracel.api.access

/**
 * Why a plugin did not get a capability.
 *
 * @since 1.0.x
 */
public sealed interface AccessError {
    /**
     * The admin narrowed this plugin's grants, and [grant] is not among them.
     *
     * @property grant the grant that is missing.
     */
    public data class NotGranted(public val grant: Grant) : AccessError

    /**
     * The code that asked does not belong to [plugin]: no connecting in
     * someone else's name.
     *
     * @property plugin the plugin somebody tried to connect as.
     */
    public data class NotYourPlugin(public val plugin: String) : AccessError

    /**
     * The plugin is not enabled, so it cannot connect.
     *
     * @property plugin the plugin that tried to connect.
     */
    public data class NotEnabled(public val plugin: String) : AccessError

    /**
     * The admin has not allowed destructive operations (`allow-destructive`
     * in `config.toml`), to anyone.
     */
    public data object DestructiveNotAllowed : AccessError

    /**
     * The connection was closed, by the plugin, by its disabling, or by
     * `Tracel` stopping.
     */
    public data object Revoked : AccessError
}
