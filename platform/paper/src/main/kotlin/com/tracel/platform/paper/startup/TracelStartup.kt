package com.tracel.platform.paper.startup

import com.tracel.platform.common.Versions
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.util.text.Messages
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.config.*
import com.tracel.platform.paper.features.maintenance.SetupState
import com.tracel.platform.paper.services.DiskGuard
import com.tracel.platform.paper.util.concurrent.GameClock
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.InterruptedImport
import com.tracel.storage.format.StoreFormat
import io.papermc.paper.command.brigadier.MessageComponentSerializer
import org.tomlj.Toml

/**
 * Opens the store and puts `Tracel` together. Throws if the server must not run with it.
 */
internal fun enableTracel(plugin: TracelPlugin): TracelRuntime {
    GameClock.start(plugin)
    // A development build runs only in developer mode
    Developer.require(plugin.pluginMeta.version)
    val forwardCompatible = MinecraftVersion.check(plugin.server.minecraftVersion, plugin)

    plugin.dataFolder.mkdirs()
    val database = plugin.dataFolder.resolve("database")
    // No room to write history: the server does not start. Nothing is opened before this
    DiskGuard.requireRoom(database)
    val setup = SetupState(plugin.dataFolder.toPath())
    val settings = loadSettings(plugin, setup)

    val storage = TracelStorage.open(database.toPath(), settings.store)
    resumeImport(plugin, storage)
    migrateStore(plugin, storage)

    val runtime = TracelRuntime(
        plugin = plugin,
        settings = settings,
        setup = setup,
        storage = storage,
        database = database,
        forwardCompatible = forwardCompatible,
    )
    runtime.start()
    plugin.logger.info("Tracel ${plugin.pluginMeta.version} enabled.")
    return runtime
}

/**
 * Migrate the store to the latest format.
 */
internal fun migrateStore(plugin: TracelPlugin, storage: TracelStorage) {
    val outcome = StoreFormat.ensure(storage)
    if (outcome.migrated) plugin.logger.info("Migrated the database from format ${outcome.from} to ${outcome.to}.")
}

/**
 * Resume an interrupted import.
 */
internal fun resumeImport(plugin: TracelPlugin, storage: TracelStorage) {
    val pending = InterruptedImport.pending(storage) ?: return
    plugin.logger.info("Finishing the import of ${pending.file}, which was cut short.")
    InterruptedImport.resume(storage)
    plugin.logger.info("Import finished.")
}

// Writes the config first if there is none, and the setup begins
private fun loadSettings(plugin: TracelPlugin, setup: SetupState): Settings {
    val configFile = plugin.dataFolder.resolve("config.toml")
    val firstRun = !configFile.exists()
    if (firstRun) plugin.saveResource("config.toml", false)
    TomlMigrator.migrateFile(
        configFile.toPath(), Versions.Format.CONFIG, FileVersions.CONFIG_STEPS, plugin.logger, announce = !firstRun,
    )
    if (firstRun) setup.begin()
    val config = Toml.parse(configFile.toPath())
    config.errors().forEach { plugin.logger.severe(it.toString()) }
    Messages.load(plugin.dataFolder, plugin.logger)
    Messages.tooltip = { MessageComponentSerializer.message().serialize(it) }

    val settings = readSettings(
        config.getTable("advanced"),
        config.getTable("rollback"),
        complain = { plugin.logger.severe(it) },
        paste = config.getTable("paste"),
        purge = config.getTable("purge"),
        logging = config.getTable("logging"),
        updates = config.getTable("updates"),
        api = config.getTable("api"),
        lookup = config.getTable("lookup"),
    )
    ScopeLimits.rollbackMaxBlocks = settings.rollbackMaxRadius
    ScopeLimits.nearRadius = settings.nearRadius
    return settings
}
