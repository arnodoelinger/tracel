package com.tracel.platform.paper.startup

import com.tracel.platform.common.server.Platform
import com.tracel.platform.common.startup.prepare
import com.tracel.platform.common.util.text.Messages
import com.tracel.platform.paper.TracelPlugin
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.InterruptedImport
import com.tracel.storage.format.StoreFormat
import io.papermc.paper.command.brigadier.MessageComponentSerializer

/**
 * Opens the store and puts `Tracel` together. Throws if the server must not run with it.
 */
internal fun enableTracel(plugin: TracelPlugin, platform: Platform): TracelRuntime {
    val opening = platform.prepare()
    Messages.tooltip = { MessageComponentSerializer.message().serialize(it) }

    val storage = TracelStorage.open(platform.database, opening.settings.store)
    resumeImport(platform, storage)
    migrateStore(platform, storage)

    val runtime = TracelRuntime(
        plugin = plugin,
        platform = platform,
        settings = opening.settings,
        setup = opening.setup,
        storage = storage,
        forwardCompatible = opening.forwardCompatible,
    )
    runtime.start()
    platform.logger.info("Tracel ${platform.version} enabled.")
    return runtime
}

/**
 * Migrate the store to the latest format.
 */
internal fun migrateStore(platform: Platform, storage: TracelStorage) {
    val outcome = StoreFormat.ensure(storage)
    if (outcome.migrated) platform.logger.info("Migrated the database from format ${outcome.from} to ${outcome.to}.")
}

/**
 * Resume an interrupted import.
 */
internal fun resumeImport(platform: Platform, storage: TracelStorage) {
    val pending = InterruptedImport.pending(storage) ?: return
    platform.logger.info("Finishing the import of ${pending.file}, which was cut short.")
    InterruptedImport.resume(storage)
    platform.logger.info("Import finished.")
}
