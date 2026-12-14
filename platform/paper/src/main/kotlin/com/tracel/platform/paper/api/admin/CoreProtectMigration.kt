package com.tracel.platform.paper.api.admin

import com.tracel.api.admin.AdminError
import com.tracel.api.admin.Migration
import com.tracel.api.admin.MigrationOutcome
import com.tracel.api.admin.MigrationOutlook
import com.tracel.api.admin.MigrationSource
import com.tracel.api.result.Res
import com.tracel.engine.log.foreign.NoRoomForImport
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.rescue
import com.tracel.platform.paper.integration.coreprotect.CoreProtectImport
import com.tracel.platform.paper.integration.coreprotect.source.CoreProtectDatabase
import com.tracel.platform.paper.integration.coreprotect.source.CoreProtectLocation
import com.tracel.platform.paper.integration.coreprotect.source.CoreProtectLocator
import com.tracel.platform.paper.integration.coreprotect.translate.ServerImportPlatform
import com.tracel.platform.paper.services.TracelServices
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.util.units.MILLIS_PER_SECOND
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant

/**
 * [Migration] over what `CoreProtect` left in its folder.
 */
internal class CoreProtectMigration(
    private val services: TracelServices,
    private val signer: String,
    private val alive: () -> Boolean,
    private val claim: () -> Boolean,
    private val release: () -> Unit,
) : Migration {
    private val importer =
        CoreProtectImport(services.storage.foreign, ServerImportPlatform) { work -> services.purgeGate.slice(slice = work) }

    private class Source(val location: CoreProtectLocation) : MigrationSource {
        override fun toString(): String = location.toString()
    }

    override fun locate(): Res<MigrationSource, AdminError> {
        if (!alive()) return Res.Err(AdminError.Revoked)
        val plugins = services.plugin.dataFolder.toPath().toAbsolutePath().parent
        return CoreProtectLocator.find(plugins)?.let { Res.Ok(Source(it)) } ?: Res.Err(AdminError.NoSource)
    }

    override suspend fun outlook(source: MigrationSource): Res<MigrationOutlook, AdminError> {
        if (!alive()) return Res.Err(AdminError.Revoked)
        val location = (source as Source).location
        return rescue({ failure -> Res.Err(errorOf(failure)) }) {
            val outlook = withContext(Dispatchers.IO) { CoreProtectDatabase.open(location).use { importer.outlook(it) } }
            Res.Ok(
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
    ): Res<MigrationOutcome, AdminError> {
        if (!alive()) return Res.Err(AdminError.Revoked)
        val location = (source as Source).location
        if (!claim()) return Res.Err(AdminError.Busy)
        try {
            return rescue({ failure -> Res.Err(errorOf(failure)) }) {
                onStart()
                services.plugin.logger.info("CoreProtect import from $location started by $signer.")
                services.purgeGate.awaitIdle(onWait)
                val outcome = withContext(Dispatchers.IO) {
                    CoreProtectDatabase.open(location).use { database -> importer.run(database, stop, progress) }
                }
                val tally = outcome.tally
                val taken = tally.taken.values.sum()
                services.plugin.logger.info(
                    "CoreProtect import ${if (outcome.stopped) "paused" else "finished"}: " +
                            "$taken records from ${tally.rows} rows in ${outcome.tookMillis / MILLIS_PER_SECOND} s.",
                )
                Res.Ok(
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
            services.plugin.logger.warning(
                "CoreProtect import refused. This database numbers its own history from the start.",
            )
            return AdminError.NoRoom
        }
        Telemetry.error(failure)
        services.plugin.logger.failed("CoreProtect import failed", failure)
        return AdminError.Failed(failure.messageOrName())
    }
}
