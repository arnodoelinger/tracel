package com.tracel.platform.common.api

import com.tracel.api.TracelSession
import com.tracel.api.access.AccessError
import com.tracel.api.access.TracelConnection
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.RecordKind
import com.tracel.api.internal.ApiBackend
import com.tracel.api.internal.ApiHolder
import com.tracel.api.result.Result
import com.tracel.api.world.LookupArea
import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.rescue
import com.tracel.platform.common.api.addon.AddonGuard
import com.tracel.platform.common.api.addon.AddonManager
import com.tracel.platform.common.api.addon.AddonWrites
import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.api.addon.Handlers
import com.tracel.platform.common.api.addon.Owned
import com.tracel.platform.common.config.ApiSettings
import com.tracel.platform.common.lifecycle.Part
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

private const val FEED_RETRY_MILLIS = 5_000L

/**
 * What stands behind `Tracel`'s public API while it runs.
 */
public class TracelBackend(
    private val scope: CoroutineScope,
    private val logger: Logger,
    private val host: ApiHost,
    private val access: ApiSettings,
    private val capabilities: Capabilities,
    reads: (open: () -> Boolean) -> HistoryReads,
    writes: (running: () -> Boolean) -> AddonWrites,
) : ApiBackend, Part {
    @Volatile
    private var running = false
    private val connections: MutableSet<PluginConnection> = ConcurrentHashMap.newKeySet()

    override val reads: HistoryReads = reads { running }

    private val addons = AddonManager(
        logger,
        isPluginEnabled = host::isEnabled,
        extensions = Extensions.live,
        writes = writes { running },
        handlers = Handlers(Extensions.live, ::feed, logger),
        guards = { addon, trip -> AddonGuard(addon, logger, trip, excused = access.excuses(addon)) },
        connect = { addon -> connection(host.ownerOf(addon)) },
    )

    /**
     * Publishes the API and enables the addons that registered early.
     */
    override fun start() {
        running = true
        addons.start()
        ApiHolder.attach(this)
    }

    /**
     * Disables every addon, then withdraws the API.
     */
    override suspend fun stop() {
        ApiHolder.detach()
        running = false
        connections.toList().forEach(PluginConnection::close)
        addons.stop()
    }

    override fun connect(plugin: Any, caller: Class<*>?): Result<TracelConnection, AccessError> {
        val user = requireNotNull(host.user(plugin)) { "Only a plugin or a mod can connect, not $plugin." }
        if (caller == null || !user.owns(caller)) return Result.Error(AccessError.NotYourPlugin(user.name))
        if (!user.isEnabled) return Result.Error(AccessError.NotEnabled(user.name))
        return Result.Ok(connection(user))
    }

    override fun registerAddon(addon: Any): Unit = addons.register(addon)

    override fun session(name: String): TracelSession = OwnedSession(name, Owned { resource, failure ->
        logger.failed("Session \"$name\" failed to close $resource", failure)
    })

    private fun connection(owner: ApiUser): PluginConnection =
        PluginConnection(
            access = access,
            capabilities = capabilities,
            owner = owner,
            reads = reads,
            running = { running },
            closed = connections::remove,
        ).also { connections += it }

    private fun feed(only: Set<RecordKind>, sink: (HistoryRecord) -> Unit): AutoCloseable {
        val job = scope.launch {
            while (isActive) {
                rescue({ failure ->
                    logger.failed("Addon record feed failed", failure, Then.RETRYING)
                    delay(FEED_RETRY_MILLIS.milliseconds)
                }) {
                    reads.watch(LookupArea.Server) {
                        what {
                            exceptNatural()
                            if (only.isNotEmpty()) only(*only.toTypedArray())
                        }
                    }.collect { sink(it) }
                    return@launch
                }
            }
        }
        return AutoCloseable { job.cancel() }
    }

    private class OwnedSession(override val name: String, private val owned: Owned) : TracelSession {
        override val isClosed: Boolean get() = owned.isClosed

        override fun <T : AutoCloseable> own(resource: T): T = owned.own(resource)

        override fun close() = owned.close()
    }
}
