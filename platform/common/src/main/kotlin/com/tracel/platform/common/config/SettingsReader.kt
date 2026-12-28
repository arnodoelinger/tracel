package com.tracel.platform.common.config

import com.tracel.api.access.Grant
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.store.admin.PurgeCategory
import com.tracel.engine.store.admin.StoreLocks
import com.tracel.engine.store.admin.StoreSettings
import com.tracel.engine.store.admin.StoreSync
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.tick.GovernorSettings
import com.tracel.platform.common.util.units.parseBytes
import com.tracel.platform.common.util.units.parseDuration
import org.tomlj.TomlArray
import org.tomlj.TomlTable
import java.net.URI
import java.util.*

private val FOREVER = setOf("forever", "never", "off")
private val UNLIMITED = setOf("unlimited", "none", "off")
private val LOG_KINDS = listOf("blocks", "items", "events", "entities", "entity-damage", "positions", "worldedit", "unseen", "before-tracel")

private const val ENABLED = "enabled"
private const val NANOS_PER_MILLI = 1_000_000L
private const val TICK_MILLIS = 50L

/**
 * `Tracel` settings.
 */
public fun readSettings(
    advanced: TomlTable?,
    rollback: TomlTable? = null,
    complain: (String) -> Unit = {},
    paste: TomlTable? = null,
    purge: TomlTable? = null,
    logging: TomlTable? = null,
    updates: TomlTable? = null,
    api: TomlTable? = null,
    lookup: TomlTable? = null,
    startup: TomlTable? = null,
): Settings {
    (val memtableBytes, val maxFrozenMemtables, val sync1 = sync) = StoreSettings()

    val sync = advanced.setting("advanced", "sync", sync1, complain) { parseSync(it.toString()) }

    val memtable = advanced.setting("advanced", "memtable-size", memtableBytes, complain) {
        parseBytes(it.toString())?.takeIf { bytes -> bytes >= StoreSettings.MIN_MEMTABLE_BYTES }
    }

    val pending = advanced.setting("advanced", "max-pending-flushes", maxFrozenMemtables, complain) {
        (it as? Number)?.toInt()?.takeIf { count -> count >= StoreSettings.MIN_PENDING_FLUSHES }
    }

    val slots = advanced.setting("advanced", "capture-ring-slots", StoreSettings.DEFAULT_RING_SLOTS, complain) {
        (it as? Number)?.toInt()?.takeIf { n -> n >= MIN_RING_SLOTS && n.countOneBits() == 1 }
    }

    val encrypted = advanced.setting("advanced", "encryption", false, complain) { it as? Boolean }
    val keyFile = advanced.setting("advanced", "key-file", "", complain) { (it as? String)?.trim() }
    val mirror = advanced.setting("advanced", "mirror", "", complain) { (it as? String)?.trim() }

    val entityRestoreLimit = rollback.setting(
        "rollback", "entity-restore-limit", DEFAULT_ENTITY_RESTORE_LIMIT, complain,
    ) {
        if (it.toString().trim().lowercase() in UNLIMITED) Int.MAX_VALUE
        else (it as? Number)?.toInt()?.takeIf { limit -> limit >= 0 }
    }

    val blockConfirmLimit = rollback.setting(
        "rollback", "block-confirm-limit", DEFAULT_BLOCK_CONFIRM_LIMIT, complain,
    ) {
        if (it.toString().trim().lowercase() in UNLIMITED) Int.MAX_VALUE
        else (it as? Number)?.toInt()?.takeIf { limit -> limit >= 0 }
    }

    val undoDepth = rollback.setting("rollback", "undo-depth", RollbackJobs.UNDO_DEPTH, complain) {
        (it as? Number)?.toInt()?.takeIf { depth -> depth in 1..MAX_UNDO_DEPTH }
    }

    val nearRadius = lookup.setting("lookup", "near-radius", ScopeLimits.DEFAULT_NEAR_RADIUS, complain) {
        (it as? Number)?.toInt()?.takeIf { radius -> radius in 1..ScopeLimits.MAX_BLOCK_RADIUS }
    }

    val maxRadius = rollback.setting(
        "rollback", "max-radius", DEFAULT_ROLLBACK_MAX_RADIUS, complain,
    ) {
        if (it.toString().trim().lowercase() in UNLIMITED) Int.MAX_VALUE
        else (it as? Number)?.toInt()?.takeIf { radius -> radius > 0 }
    }.takeIf { it != Int.MAX_VALUE }

    (val minNanos, val maxNanos) = GovernorSettings()
    val minTickTime = rollback.setting(
        "rollback", "min-tick-time", minNanos / NANOS_PER_MILLI, complain,
    ) {
        parseDuration(it.toString().trim().lowercase())?.takeIf { millis -> millis in 1..TICK_MILLIS }
    }
    val maxTickTime = rollback.setting(
        "rollback", "max-tick-time", maxNanos / NANOS_PER_MILLI, complain,
    ) {
        parseDuration(it.toString().trim().lowercase())?.takeIf { millis -> millis in minTickTime..TICK_MILLIS }
    }

    val pasteUrl = paste.setting("paste", "paste-url", DEFAULT_PASTE_URL, complain) {
        it.toString().trim().takeIf { url -> runCatching { URI(url) }.getOrNull()?.scheme in setOf("http", "https") }
    }
    val pasteExpire = paste.setting("paste", "paste-expire", DEFAULT_PASTE_EXPIRE, complain) {
        it.toString().trim().takeIf { value -> pasteExpireName(value) != null }
    }
    val pasteBurn = paste.setting("paste", "paste-burn", false, complain) { it as? Boolean }

    val checkUpdates = updates.setting("updates", "check", true, complain) { it as? Boolean }

    val developerMode = startup.setting("startup", "developer-mode", false, complain) { it as? Boolean }
    val forwardCompatibility = startup.setting("startup", "forward-compatibility-mode", false, complain) { it as? Boolean }

    val autoPurge = purge.setting("purge", "auto-purge", false, complain) { it as? Boolean }
    val purgeInterval = purge.setting("purge", "interval", DEFAULT_PURGE_INTERVAL_MILLIS, complain) {
        parseDuration(it.toString().trim().lowercase())
            ?.takeIf { millis -> millis >= MIN_PURGE_INTERVAL_MILLIS }
    }
    val keepKeys = PurgeCategory.entries.map { "keep-${it.name.lowercase()}" }.toSet()
    purge?.keySet()?.filter { it.startsWith("keep") && it !in keepKeys }?.forEach {
        complain("purge.$it is not a setting Tracel knows. Known: ${keepKeys.joinToString()}.")
    }
    val keep = PurgeCategory.entries.associateWith { category ->
        val key = "keep-${category.name.lowercase()}"
        val raw = purge?.get(key) ?: return@associateWith DEFAULT_PURGE_KEEP_MILLIS
        val text = raw.toString().trim().lowercase()
        if (text in FOREVER) return@associateWith null
        parseDuration(text)?.takeIf { millis -> millis > 0 } ?: run {
            complain("purge.$key: \"$raw\" is not a duration. Nothing in this category is deleted.")
            null
        }
    }

    return Settings(
        store = StoreSettings(
            memtableBytes = memtable,
            maxFrozenMemtables = pending,
            sync = sync,
            ringSlots = slots,
            locks = StoreLocks(encrypted, keyFile.ifEmpty { null }, mirror.ifEmpty { null }),
        ),
        entityRestoreLimit = entityRestoreLimit,
        blockConfirmLimit = blockConfirmLimit,
        undoDepth = undoDepth,
        nearRadius = nearRadius,
        rollbackMaxRadius = maxRadius,
        logging = readLogging(logging, complain),
        governor = GovernorSettings(minNanos = minTickTime * NANOS_PER_MILLI, maxNanos = maxTickTime * NANOS_PER_MILLI),
        paste = PasteSettings(pasteUrl, checkNotNull(pasteExpireName(pasteExpire)), pasteBurn),
        updates = UpdateSettings(checkUpdates),
        autoPurge = AutoPurgeSettings(autoPurge, purgeInterval, keep),
        api = ApiSettings(
            readGrants(api, complain),
            readSlowpokes(api, complain),
            api.setting("api", "allow-destructive", false, complain) { it as? Boolean },
        ),
        startup = StartupSettings(developerMode, forwardCompatibility),
    )
}

private fun readLogging(logging: TomlTable?, complain: (String) -> Unit): LoggingSettings {
    val everywhere = readKinds("logging", logging, LoggingSettings(), complain)
    val byWorld = TreeMap<String, LoggingSettings>(String.CASE_INSENSITIVE_ORDER)
    for (name in logging?.keySet().orEmpty()) {
        val section = "logging.$name"
        val world = logging?.get(listOf(name)) as? TomlTable ?: continue
        for (key in world.keySet()) if (key != ENABLED && key !in LOG_KINDS) {
            complain("$section.$key is not a setting Tracel knows. Known: $ENABLED, ${LOG_KINDS.joinToString()}.")
        }
        val enabled = world.setting(section, ENABLED, true, complain) { it as? Boolean }
        byWorld[name] = if (enabled) readKinds(section, world, everywhere, complain) else NOTHING_LOGGED
    }
    return everywhere.copy(
        ignoredBlocks = logging.names("ignored-blocks", complain).mapTo(HashSet(), ::namespaced),
        ignoredItems = logging.names("ignored-items", complain).mapTo(HashSet(), ::namespaced),
        ignoredPlayers = logging.names("ignored-players", complain),
        worlds = byWorld,
    )
}

private val NOTHING_LOGGED = LoggingSettings(
    blocks = false,
    items = false,
    entities = false,
    events = false,
    positions = false,
    entityDamage = false,
    worldEdit = false,
    unseen = false,
    predates = false,
)

private fun readKinds(
    section: String,
    table: TomlTable?,
    base: LoggingSettings,
    complain: (String) -> Unit,
): LoggingSettings {
    fun kind(key: String, default: Boolean) = table.setting(section, key, default, complain) { it as? Boolean }
    return LoggingSettings(
        blocks = kind("blocks", base.blocks),
        items = kind("items", base.items),
        entities = kind("entities", base.entities),
        events = kind("events", base.events),
        positions = kind("positions", base.positions),
        entityDamage = kind("entity-damage", base.entityDamage),
        worldEdit = kind("worldedit", base.worldEdit),
        unseen = kind("unseen", base.unseen),
        predates = kind("before-tracel", base.predates),
    )
}

private fun TomlTable?.names(key: String, complain: (String) -> Unit): Set<String> =
    setting("logging", key, emptySet(), complain) { raw ->
        (raw as? TomlArray)?.toList()?.map { it.toString().trim().lowercase() }?.filter(String::isNotEmpty)?.toSet()
    }

private fun namespaced(id: String): String = if (':' in id) id else "minecraft:$id"

private fun readSlowpokes(api: TomlTable?, complain: (String) -> Unit): Set<String> {
    val raw = api?.get("excuse-slowpokes") ?: return emptySet()
    val names = (raw as? TomlArray)?.toList() ?: run {
        complain("api.excuse-slowpokes: \"$raw\" is not a list of addon IDs. Nobody is excused.")
        return emptySet()
    }
    return names.mapTo(HashSet()) { it.toString().lowercase() }
}

private fun readGrants(api: TomlTable?, complain: (String) -> Unit): Map<String, Set<Grant>> {
    val raw = api?.get("grants") ?: return emptyMap()
    val table = raw as? TomlTable ?: run {
        complain("api.grants: \"$raw\" is not a table of plugin names. Every plugin keeps every grant.")
        return emptyMap()
    }
    val out = HashMap<String, Set<Grant>>()
    for (plugin in table.keySet()) {
        val names = (table.get(listOf(plugin)) as? TomlArray)?.toList() ?: run {
            complain("api.grants.$plugin: not a list of grants like [\"rollback\"]. It gets none.")
            continue
        }
        out[plugin.lowercase()] = names.mapNotNullTo(HashSet()) { name ->
            Grant.named(name.toString()) ?: run {
                val known = Grant.entries.joinToString { it.configName }
                complain("api.grants.$plugin: \"$name\" is not a grant. The grants are $known.")
                null
            }
        }
    }
    return out
}

private fun <T> TomlTable?.setting(
    section: String,
    key: String,
    default: T,
    complain: (String) -> Unit,
    parse: (Any) -> T?,
): T {
    val raw = this?.get(key) ?: return default
    parse(raw)?.let { return it }
    complain("$section.$key: \"$raw\" is not a value Tracel can use. Keeping the default ($default).")
    return default
}

public fun parseSync(value: String): StoreSync? =
    when (value.trim().lowercase()) {
        "every-batch" -> StoreSync.EveryBatch
        "never" -> StoreSync.Never
        else -> parseDuration(value.trim().lowercase())?.takeIf { it > 0 }?.let(StoreSync::Interval)
    }
