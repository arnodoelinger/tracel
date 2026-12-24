package com.tracel.platform.paper.config

import com.tracel.api.access.Grant
import com.tracel.engine.rollback.job.RollbackJobRepository
import com.tracel.engine.store.admin.PurgeCategory
import com.tracel.engine.store.admin.StoreSettings
import com.tracel.model.world.WorldId
import com.tracel.platform.paper.integration.privatebin.PrivateBin
import com.tracel.platform.paper.services.monitoring.GovernorSettings
import com.tracel.platform.paper.util.units.MILLIS_PER_DAY
import com.tracel.platform.paper.util.units.MILLIS_PER_MINUTE
import org.bukkit.Bukkit
import org.bukkit.World

private val PASTE_SPAN = Regex("""(\d+)([mhdw])""")

const val DEFAULT_PURGE_INTERVAL_MILLIS = 90L * MILLIS_PER_DAY
const val DEFAULT_PURGE_KEEP_MILLIS = 90L * MILLIS_PER_DAY
const val MIN_PURGE_INTERVAL_MILLIS = 10L * MILLIS_PER_MINUTE
const val MIN_RING_SLOTS = 1024
const val DEFAULT_ENTITY_RESTORE_LIMIT = 256
const val DEFAULT_ROLLBACK_MAX_RADIUS = 256
const val DEFAULT_BLOCK_CONFIRM_LIMIT = 128_000
const val DEFAULT_NEAR_RADIUS = 16
const val MAX_UNDO_DEPTH = 1000
const val DEFAULT_PASTE_URL = "https://privatebin.net"
const val DEFAULT_PASTE_EXPIRE = "3d"

/**
 * `Tracel` settings.
 *
 * @see StoreSettings
 */
internal data class Settings(
    val store: StoreSettings = StoreSettings(),
    val entityRestoreLimit: Int = DEFAULT_ENTITY_RESTORE_LIMIT,
    val blockConfirmLimit: Int = DEFAULT_BLOCK_CONFIRM_LIMIT,
    val undoDepth: Int = RollbackJobRepository.UNDO_DEPTH,
    val nearRadius: Int = DEFAULT_NEAR_RADIUS,
    val rollbackMaxRadius: Int? = DEFAULT_ROLLBACK_MAX_RADIUS,
    val logging: LoggingSettings = LoggingSettings(),
    val governor: GovernorSettings = GovernorSettings(),
    val paste: PasteSettings = PasteSettings(),
    val updates: UpdateSettings = UpdateSettings(),
    val autoPurge: AutoPurgeSettings = AutoPurgeSettings(),
    val api: ApiSettings = ApiSettings(),
)

/**
 * What other plugins may do through the API: [grants] by plugin, and whether any of them
 * may do what cannot be undone, purge and import ([allowDestructive]).
 */
data class ApiSettings(
    val grants: Map<String, Set<Grant>> = emptyMap(),
    val slowpokes: Set<String> = emptySet(),
    val allowDestructive: Boolean = false,
) {
    /**
     * What [plugin] may do: everything, unless the admin listed it.
     */
    fun grantsOf(plugin: String): Set<Grant> = grants[plugin.lowercase()] ?: Grant.entries.toSet()

    /**
     * Whether addon [id] keeps running when it stalls or hangs.
     */
    fun excuses(id: String): Boolean = id.lowercase() in slowpokes
}

/**
 * The automatic purge: off unless asked, and how long each category of history is [keep]t.
 */
data class AutoPurgeSettings(
    val enabled: Boolean = false,
    val intervalMillis: Long = DEFAULT_PURGE_INTERVAL_MILLIS,
    val keep: Map<PurgeCategory, Long?> = PurgeCategory.entries.associateWith { DEFAULT_PURGE_KEEP_MILLIS },
)

/**
 * What gets written to the history. Every kind is on unless it is turned off.
 */
data class LoggingSettings(
    val blocks: Boolean = true,
    val items: Boolean = true,
    val entities: Boolean = true,
    val events: Boolean = true,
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
     * What is logged in [world].
     */
    fun at(world: World): LoggingSettings = if (worlds.isEmpty()) this else worlds[world.name] ?: this

    /**
     * What is logged in [world], if it exists.
     */
    fun at(world: WorldId): LoggingSettings =
        if (worlds.isEmpty()) this else Bukkit.getWorld(world.uuid)?.let(::at) ?: this

    /**
     * Whether [logs] holds for some world.
     */
    fun anywhere(logs: (LoggingSettings) -> Boolean): Boolean = logs(this) || worlds.values.any(logs)
}

/**
 * Where a lookup export goes.
 */
data class PasteSettings(
    val url: String = DEFAULT_PASTE_URL,
    val expire: String = checkNotNull(pasteExpireName(DEFAULT_PASTE_EXPIRE)),
    val burn: Boolean = false,
)

/**
 * `3d` as a `PrivateBin` server calls it, `3day`. Its own names, `never` among them,
 * pass as they are.
 */
internal fun pasteExpireName(text: String): String? {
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
 * How far a scope may reach.
 */
object ScopeLimits {
    const val MAX_BLOCK_RADIUS: Int = 1024
    const val MAX_CHUNK_RADIUS: Int = MAX_BLOCK_RADIUS shr 4

    @Volatile
    var rollbackMaxBlocks: Int? = MAX_BLOCK_RADIUS

    @Volatile
    var nearRadius: Int = DEFAULT_NEAR_RADIUS
}

/**
 * Whether to look for a newer `Tracel` on `GitHub` and tell operators about it.
 */
data class UpdateSettings(val check: Boolean = true)
