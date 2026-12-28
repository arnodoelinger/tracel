package com.tracel.platform.common.startup

import com.tracel.platform.common.monitoring.report
import com.tracel.engine.store.admin.HistoryDamaged
import java.util.logging.Logger
import com.tracel.engine.store.admin.HistoryLocked
import com.tracel.engine.common.io.report
import com.tracel.engine.common.io.Trouble
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.store.admin.ImportInterrupted
import com.tracel.engine.store.admin.StoreFormatException
import com.tracel.platform.common.Versions
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.config.FileVersions
import com.tracel.platform.common.config.Settings
import com.tracel.platform.common.config.TomlMigrator
import com.tracel.platform.common.config.readSettings
import com.tracel.platform.common.maintenance.setup.SetupState
import com.tracel.platform.common.monitoring.CriticalDiskSpace
import com.tracel.platform.common.monitoring.DiskGuard
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.server.Platform
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.tick.TickBudgets
import com.tracel.platform.common.util.text.Messages
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Job
import org.tomlj.Toml
import java.nio.file.Files
import java.util.logging.Level
import com.tracel.platform.common.server.game as currentGame

private const val CONFIG = "config.toml"

/**
 * What a start knows before history is opened.
 */
public class Opening(
    public val settings: Settings,
    public val setup: SetupState,
    public val forwardCompatible: Boolean,
)

/**
 * Whether this is `Tracel` refusing to start, which its message explains, and not a bug.
 */
public val Throwable.isRefusal: Boolean
    get() = this is CriticalDiskSpace || this is StoreFormatException || this is ImportInterrupted ||
        this is DeveloperModeOff || this is UnsupportedMinecraft || this is HistoryLocked ||
        this is HistoryDamaged

/**
 * Says why `Tracel` did not start, with the stack trace if that is a bug.
 */
public fun Logger.failedToStart(failure: Throwable) {
    if (failure is HistoryDamaged) report(failure)
    else if (failure.isRefusal) report(Trouble.TRACEL_DIED, failure.messageOrName())
    else report(Trouble.TRACEL_DIED, "it could not start (${failure.messageOrName()}). The server cannot run without a ledger.", failure = failure)
}

/**
 * Checks the server and reads the config. Throws if the server must not run with `Tracel`.
 */
public fun Platform.prepare(): Opening {
    currentGame = game
    TickBudgets.game = ticks
    GameClock.start(ticks)

    Files.createDirectories(folder)
    // No room to write history: the server does not start. Nothing is opened before this
    DiskGuard.requireRoom(database)
    val setup = SetupState(folder)
    val settings = loadSettings(setup)
    requireDeveloperMode(version, settings.startup.developerMode)
    val forwardCompatible = MinecraftVersion.check(minecraft, settings.startup.forwardCompatibility, logger)
    return Opening(settings, setup, forwardCompatible)
}

/**
 * Logs what breaks in the background.
 */
public fun Platform.backgroundFailures(): CoroutineExceptionHandler = CoroutineExceptionHandler { _, failure ->
    Telemetry.error(failure)
    logger.failed("Background task failed", failure)
}

/**
 * Stops the server if [job] dies: without [what] there is no ledger.
 */
public fun Platform.stopIfDies(job: Job, what: String) {
    val _ = job.invokeOnCompletion { failure ->
        if (failure == null || isStopping) return@invokeOnCompletion
        logger.report(
            Trouble.TRACEL_DIED,
            "its $what failed (${failure.messageOrName()}), and the server cannot run without a ledger.",
            failure = failure,
        )
        stop()
    }
}

// Writes the config first if there is none, and the setup begins
private fun Platform.loadSettings(setup: SetupState): Settings {
    val file = folder.resolve(CONFIG)
    val firstRun = Files.notExists(file)
    if (firstRun) {
        val shipped = checkNotNull(Platform::class.java.getResourceAsStream("/$CONFIG")) { "$CONFIG is not in the jar." }
        val _ = shipped.use { Files.copy(it, file) }
    }
    TomlMigrator.migrateFile(
        file = file,
        current = Versions.Format.CONFIG,
        steps = FileVersions.CONFIG_STEPS,
        log = logger,
        announce = !firstRun,
    )
    if (firstRun) setup.begin()
    val config = Toml.parse(file)
    config.errors().forEach { logger.severe(it.toString()) }
    Messages.load(folder.toFile(), logger)

    val settings = readSettings(
        config.getTable("advanced"),
        config.getTable("rollback"),
        complain = { logger.severe(it) },
        paste = config.getTable("paste"),
        purge = config.getTable("purge"),
        logging = config.getTable("logging"),
        updates = config.getTable("updates"),
        api = config.getTable("api"),
        lookup = config.getTable("lookup"),
        startup = config.getTable("startup"),
    )
    ScopeLimits.rollbackMaxBlocks = settings.rollbackMaxRadius
    ScopeLimits.nearRadius = settings.nearRadius
    return settings
}
