package com.tracel.platform.common.api.addon

import com.tracel.api.access.AccessError
import com.tracel.api.access.Grant
import com.tracel.api.access.TracelConnection
import com.tracel.api.actor.Actor
import com.tracel.api.addon.AddonRecorder
import com.tracel.api.admin.Admin
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.LoggingRules
import com.tracel.api.result.Result
import com.tracel.api.rollback.Rollbacks
import com.tracel.api.scrub.Scrubbing
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import com.tracel.api.write.Attribution
import com.tracel.api.write.QuietWrites
import com.tracel.api.write.WriteError
import kotlinx.coroutines.Dispatchers
import java.util.logging.Logger

internal class DetachedConnection(
    override val plugin: String,
    override val grants: Set<Grant> = Grant.entries.toSet(),
) : TracelConnection {
    @Volatile
    private var ended = false

    override val isOpen: Boolean get() = !ended
    override val reads: HistoryReads get() = error("A detached connection reads nothing.")
    override val logging: LoggingRules get() = error("A detached connection logs nothing.")
    override val scrubbing: Scrubbing get() = error("A detached connection has no players.")
    override val rollbacks: Result<Rollbacks, AccessError> get() = Result.Error(AccessError.Revoked)
    override val admin: Result<Admin, AccessError> get() = Result.Error(AccessError.Revoked)
    override val attribution: Result<Attribution, AccessError> get() = Result.Error(AccessError.Revoked)
    override val quiet: Result<QuietWrites, AccessError> get() = Result.Error(AccessError.Revoked)

    override fun close() {
        ended = true
    }
}

private object NoWrites : AddonWrites {
    override fun recorder(addon: String, owned: Owned): AddonRecorder = error("No recorder here.")

    override fun reconcile(kind: String) = Unit

    override suspend fun record(
        addon: String,
        name: NamespacedName,
        text: String,
        by: Actor?,
        at: BlockPlace?,
    ): Result<Unit, WriteError> = Result.Error(WriteError.Unsupported("Nothing is written here."))
}

internal fun addonManager(
    logger: Logger,
    extensions: Extensions,
    connection: TracelConnection = DetachedConnection("Test"),
    records: RecordFeed = { _, _ -> AutoCloseable {} },
) = AddonManager(
    logger,
    isPluginEnabled = { true },
    extensions = extensions,
    writes = NoWrites,
    handlers = Handlers(extensions, records, logger),
    guards = { id, trip -> AddonGuard(id, logger, trip, lane = Dispatchers.Unconfined) },
    connect = { connection },
)
