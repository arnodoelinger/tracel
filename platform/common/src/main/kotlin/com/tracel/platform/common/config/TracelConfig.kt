package com.tracel.platform.common.config

import com.tracel.api.access.Grant
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.store.admin.PurgeCategory
import com.tracel.engine.store.admin.StoreSettings
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.integration.privatebin.PrivateBin
import com.tracel.platform.common.tick.GovernorSettings
import com.tracel.platform.common.util.units.MILLIS_PER_DAY
import com.tracel.platform.common.util.units.MILLIS_PER_MINUTE

private val PASTE_SPAN = Regex("""(\d+)([mhdw])""")

public const val DEFAULT_PURGE_INTERVAL_MILLIS: Long = 90L * MILLIS_PER_DAY
public const val DEFAULT_PURGE_KEEP_MILLIS: Long = 90L * MILLIS_PER_DAY
public const val MIN_PURGE_INTERVAL_MILLIS: Long = 10L * MILLIS_PER_MINUTE
public const val MIN_RING_SLOTS: Int = 1024
public const val DEFAULT_ENTITY_RESTORE_LIMIT: Int = 256
public const val DEFAULT_ROLLBACK_MAX_RADIUS: Int = 256
public const val DEFAULT_BLOCK_CONFIRM_LIMIT: Int = 128_000
public const val MAX_UNDO_DEPTH: Int = 1000
public const val DEFAULT_PASTE_URL: String = "https://privatebin.net"
public const val DEFAULT_PASTE_EXPIRE: String = "3d"

/**
 * `Tracel` settings.
 *
 * @see StoreSettings
 */
public data class Settings(
    val store: StoreSettings = StoreSettings(),
    val entityRestoreLimit: Int = DEFAULT_ENTITY_RESTORE_LIMIT,
    val blockConfirmLimit: Int = DEFAULT_BLOCK_CONFIRM_LIMIT,
    val undoDepth: Int = RollbackJobs.UNDO_DEPTH,
    val nearRadius: Int = ScopeLimits.DEFAULT_NEAR_RADIUS,
    val rollbackMaxRadius: Int? = DEFAULT_ROLLBACK_MAX_RADIUS,
    val logging: LoggingSettings = LoggingSettings(),
    val governor: GovernorSettings = GovernorSettings(),
    val paste: PasteSettings = PasteSettings(),
    val updates: UpdateSettings = UpdateSettings(),
    val autoPurge: AutoPurgeSettings = AutoPurgeSettings(),
    val api: ApiSettings = ApiSettings(),
    val startup: StartupSettings = StartupSettings(),
)

/**
 * What other plugins may do through the API: [grants] by plugin, and whether any of them
 * may do what cannot be undone, purge and import ([allowDestructive]).
 */
public data class ApiSettings(
    val grants: Map<String, Set<Grant>> = emptyMap(),
    val slowpokes: Set<String> = emptySet(),
    val allowDestructive: Boolean = false,
) {
    /**
     * What [plugin] may do: everything, unless the admin listed it.
     */
    public fun grantsOf(plugin: String): Set<Grant> = grants[plugin.lowercase()] ?: Grant.entries.toSet()

    /**
     * Whether addon [id] keeps running when it stalls or hangs.
     */
    public fun excuses(id: String): Boolean = id.lowercase() in slowpokes
}

/**
 * The automatic purge: off unless asked, and how long each category of history is [keep]t.
 */
public data class AutoPurgeSettings(
    val enabled: Boolean = false,
    val intervalMillis: Long = DEFAULT_PURGE_INTERVAL_MILLIS,
    val keep: Map<PurgeCategory, Long?> = PurgeCategory.entries.associateWith { DEFAULT_PURGE_KEEP_MILLIS },
)

/**
 * What gets written to the history. Every kind is on unless it is turned off.
 */
public data class LoggingSettings(
    val blocks: Boolean = true,
    val items: Boolean = true,
    val entities: Boolean = true,
    val events: Boolean = true,
    val positions: Boolean = true,
    val entityDamage: Boolean = true,
    val worldEdit: Boolean = true,
    val unseen: Boolean = true,
    val predates: Boolean = true,
    val ignoredBlocks: Set<String> = emptySet(),
    val ignoredItems: Set<String> = emptySet(),
    val ignoredPlayers: Set<String> = emptySet(),
    val worlds: Map<String, LoggingSettings> = emptyMap(),
) {
    /**
     * What is logged in the world called [name].
     */
    public fun at(name: String?): LoggingSettings = worlds[name ?: return this] ?: this

    /**
     * Whether [logs] holds for some world.
     */
    public fun anywhere(logs: (LoggingSettings) -> Boolean): Boolean = logs(this) || worlds.values.any(logs)
}

/**
 * Where a lookup export goes.
 */
public data class PasteSettings(
    val url: String = DEFAULT_PASTE_URL,
    val expire: String = checkNotNull(pasteExpireName(DEFAULT_PASTE_EXPIRE)),
    val burn: Boolean = false,
)

/**
 * `3d` as a `PrivateBin` server calls it, `3day`. Its own names, `never` among them,
 * pass as they are.
 */
public fun pasteExpireName(text: String): String? {
    val span = PASTE_SPAN.matchEntire(text) ?: return text.takeIf { PrivateBin.EXPIRE_NAME matches it }
    val [amount, unit] = span.destructured
    return amount + when (unit) {
        "m" -> "min"
        "h" -> "hour"
        "d" -> "day"
        else -> "week"
    }
}

/**
 * Whether to look for a newer `Tracel` on `GitHub` and tell operators about it.
 */
public data class UpdateSettings(val check: Boolean = true)

/**
 * What `Tracel` starts on besides a release and a Minecraft it was tested on.
 */
public data class StartupSettings(
    val developerMode: Boolean = false,
    val forwardCompatibility: Boolean = false,
)
