package com.tracel.platform.paper.api

import com.tracel.api.TracelSession
import com.tracel.api.access.AccessError
import com.tracel.api.access.TracelConnection
import com.tracel.api.history.HistoryReads
import com.tracel.api.history.HistoryRecord
import com.tracel.api.history.RecordKind
import com.tracel.api.internal.ApiBackend
import com.tracel.api.internal.ApiHolder
import com.tracel.api.result.Res
import com.tracel.api.world.LookupArea
import com.tracel.engine.common.io.Then
import com.tracel.engine.common.io.failed
import com.tracel.engine.common.io.rescue
import com.tracel.engine.ledger.ItemForms
import com.tracel.engine.rollback.foreign.ForeignSteps
import com.tracel.engine.rollback.job.RolledRecords
import com.tracel.platform.common.config.ApiSettings
import com.tracel.platform.common.lifecycle.Part
import com.tracel.platform.paper.capture.CaptureQueues
import com.tracel.platform.paper.capture.MaterialCapture
import com.tracel.platform.paper.capture.PendingCaptures
import com.tracel.platform.paper.capture.ShapeCapture
import com.tracel.platform.paper.features.addon.AddonManager
import com.tracel.platform.paper.features.addon.Extensions
import com.tracel.platform.paper.features.addon.HandlerBinder
import com.tracel.platform.paper.features.addon.Owned
import com.tracel.platform.paper.features.history.HistoryRows
import com.tracel.platform.paper.features.history.TracelReads
import com.tracel.platform.paper.features.rollback.ForeignRestorer
import org.bukkit.plugin.Plugin
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.tracel.engine.store.ActorFacts as StoredActors

private const val FEED_RETRY_MILLIS = 5_000L

/**
 * What stands behind `Tracel`'s public API while the plugin runs.
 */
internal class TracelBackend(
    private val scope: CoroutineScope,
    private val itemForms: ItemForms,
    private val actors: StoredActors,
    private val rolledRecords: RolledRecords,
    private val foreignSteps: ForeignSteps,
    private val pending: PendingCaptures,
    private val shape: ShapeCapture,
    private val material: MaterialCapture,
    private val captures: CaptureQueues,
    private val rows: HistoryRows,
    private val access: ApiSettings,
    private val foreignRestorer: ForeignRestorer,
    private val capabilities: Capabilities,
    private val plugin: Plugin,
) : ApiBackend, Part {
    @Volatile
    private var running = false
    private val connections: MutableSet<PluginConnection> = ConcurrentHashMap.newKeySet()

    private val addons = AddonManager(
        plugin.logger,
        isPluginEnabled = { name -> plugin.server.pluginManager.isPluginEnabled(name) },
        extensions = Extensions.live,
        writes = ServiceWrites(
            scope = scope,
            rolledRecords = rolledRecords,
            foreignSteps = foreignSteps,
            pending = pending,
            shape = shape,
            material = material,
            foreignRestorer = foreignRestorer,
            capabilities = capabilities,
            extensions = Extensions.live,
        ) { running },
        binders = listOf(HandlerBinder(Extensions.live, ::feed, plugin.logger)),
        connect = { addon -> connection(ownerOf(addon)) },
        excused = access::excuses,
    )

    override val reads: HistoryReads = TracelReads(
        itemForms = itemForms,
        actors = actors,
        captures = captures,
        rows = rows,
    ) { running }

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

    override fun connect(plugin: Any, caller: Class<*>?): Res<TracelConnection, AccessError> {
        require(plugin is Plugin) { "Only a plugin can connect, not ${plugin.javaClass.name}." }
        if (caller?.classLoader !== plugin.javaClass.classLoader) return Res.Err(AccessError.NotYourPlugin(plugin.name))
        if (!plugin.isEnabled) return Res.Err(AccessError.NotEnabled(plugin.name))
        return Res.Ok(connection(plugin))
    }

    override fun registerAddon(addon: Any) = addons.register(addon)

    override fun session(name: String): TracelSession = OwnedSession(name, Owned { resource, failure ->
        plugin.logger.failed("Session \"$name\" failed to close $resource", failure)
    })

    private fun ownerOf(addon: Any): Plugin {
        val loader = addon.javaClass.classLoader
        return plugin.server.pluginManager.plugins.firstOrNull { it.javaClass.classLoader === loader } ?: plugin
    }

    private fun connection(owner: Plugin): PluginConnection =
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
                    plugin.logger.failed("Addon record feed failed", failure, Then.RETRYING)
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
