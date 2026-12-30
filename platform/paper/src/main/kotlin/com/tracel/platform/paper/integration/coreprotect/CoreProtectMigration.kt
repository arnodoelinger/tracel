package com.tracel.platform.paper.integration.coreprotect

import com.tracel.api.admin.*
import com.tracel.api.result.Result
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.engine.log.foreign.ForeignHistory
import com.tracel.engine.log.foreign.NoRoomForImport
import com.tracel.platform.common.integration.coreprotect.CoreProtectImport
import com.tracel.platform.common.integration.coreprotect.source.CoreProtectDatabase
import com.tracel.platform.common.integration.coreprotect.source.CoreProtectLocation
import com.tracel.platform.common.maintenance.PurgeGate
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.units.MILLIS_PER_SECOND
import com.tracel.platform.paper.integration.coreprotect.source.CoreProtectLocator
import com.tracel.platform.paper.integration.coreprotect.translate.ServerImportPlatform
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.bukkit.plugin.Plugin
import java.time.Instant

/**
 * [Migration] over what `CoreProtect` left in its folder.
 */
internal class CoreProtectMigration(
    private val plugin: Plugin,
    foreign: ForeignHistory,
    private val purgeGate: PurgeGate,
    private val signer: String,
    private val alive: () -> Boolean,
    private val claim: () -> Boolean,
    private val release: () -> Unit,
) : Migration {
    private val importer =
        CoreProtectImport(foreign, ServerImportPlatform) { work -> purgeGate.slice(slice = work) }

    private class Source(val location: CoreProtectLocation) : MigrationSource {
        override fun toString(): String = location.toString()
    }

    override fun locate(): Result<MigrationSource, AdminError> {
        if (!alive()) return Result.Error(AdminError.Revoked)
        val plugins = plugin.dataFolder.toPath().toAbsolutePath().parent
        return CoreProtectLocator.find(plugins)?.let { Result.Ok(Source(it)) } ?: Result.Error(AdminError.NoSource)
    }

    override suspend fun outlook(source: MigrationSource): Result<MigrationOutlook, AdminError> {
        if (!alive()) return Result.Error(AdminError.Revoked)
        val location = (source as Source).location
        return rescue({ failure -> Result.Error(errorOf(failure)) }) {
            val outlook = withContext(Dispatchers.IO) { CoreProtectDatabase.open(location).use { importer.outlook(it) } }
            Result.Ok(
                MigrationOutlook(
                    outlook.left.sum(),
                    outlook.span?.let { [oldest, newest] ->
                        Instant.ofEpochMilli(oldest * MILLIS_PER_SECOND) to Instant.ofEpochMilli(newest * MILLIS_PER_SECOND)
                    },
                ),
            )
        }
    }

    override suspend fun run(
        source: MigrationSource,
        stop: () -> Boolean,
        onStart: () -> Unit,
        onWait: () -> Unit,
        progress: (done: Long, of: Long) -> Unit,
    ): Result<MigrationOutcome, AdminError> {
        if (!alive()) return Result.Error(AdminError.Revoked)
        val location = (source as Source).location
        if (!claim()) return Result.Error(AdminError.Busy)
        try {
            return rescue({ failure -> Result.Error(errorOf(failure)) }) {
                onStart()
                plugin.logger.info("CoreProtect import from $location started by $signer.")
                purgeGate.awaitIdle(onWait)
                val outcome = withContext(Dispatchers.IO) {
                    CoreProtectDatabase.open(location).use { database -> importer.run(database, stop, progress) }
                }
                val tally = outcome.tally
                val taken = tally.taken.values.sum()
                plugin.logger.info(
                    "CoreProtect import ${if (outcome.stopped) "paused" else "finished"}: " +
                            "$taken records from ${tally.rows} rows in ${outcome.tookMillis / MILLIS_PER_SECOND} s.",
                )
                Result.Ok(
                    MigrationOutcome(
                        stopped = outcome.stopped,
                        tookMillis = outcome.tookMillis,
                        rows = tally.rows,
                        taken = taken,
                        skipped = tally.skipped.values.sum(),
                        oldest = tally.oldest.takeIf { it <= tally.newest }?.let(Instant::ofEpochMilli),
                        newest = tally.newest.takeIf { tally.oldest <= it }?.let(Instant::ofEpochMilli),
                    ),
                )
            }
        } finally {
            release()
        }
    }

    private fun errorOf(failure: Exception): AdminError {
        if (failure is NoRoomForImport) {
            plugin.logger.warning(
                "CoreProtect import refused. This database numbers its own history from the start.",
            )
            return AdminError.NoRoom
        }
        Telemetry.error(failure)
        plugin.logger.failed("CoreProtect import failed", failure)
        return AdminError.Failed(failure.messageOrName())
    }
}
