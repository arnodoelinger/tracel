package com.tracel.platform.paper.listener

import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.rollback.RollbackFeature
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.engine.store.Chronicle
import com.tracel.engine.store.Counters
import com.tracel.engine.store.EventLog
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.bukkit.shadow.UnseenChanges
import com.tracel.platform.paper.bukkit.world.at
import com.tracel.platform.paper.bukkit.world.world
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.PendingCaptures
import com.tracel.platform.paper.features.lookup.Inspector
import com.tracel.platform.paper.features.rollback.MaterialRestorer
import com.tracel.platform.paper.features.rollback.StructureRestorer
import com.tracel.platform.paper.features.scrub.Scrubs
import com.tracel.platform.paper.listener.command.listenToCommands
import com.tracel.platform.paper.listener.material.inventory.CraftListener
import com.tracel.platform.paper.listener.material.inventory.HandMutationListener
import com.tracel.platform.paper.listener.material.inventory.InventoryClickListener
import com.tracel.platform.paper.listener.material.inventory.WearListener
import com.tracel.platform.paper.listener.material.item.*
import com.tracel.platform.paper.listener.material.machine.*
import com.tracel.platform.paper.listener.material.place.BlockListener
import com.tracel.platform.paper.listener.material.place.ContainerListener
import com.tracel.platform.paper.listener.material.place.HarvestListener
import com.tracel.platform.paper.listener.material.recipe.CauldronListener
import com.tracel.platform.paper.listener.material.recipe.CompostListener
import com.tracel.platform.paper.listener.session.*
import com.tracel.platform.paper.listener.session.specifics.InspectorState
import com.tracel.platform.paper.listener.support.drop.BlockDrop
import com.tracel.platform.paper.listener.support.drop.BlockReleaseQueue
import com.tracel.platform.paper.listener.support.drop.HullDrop
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.listener.support.redstone.RedstoneTrigger
import com.tracel.platform.paper.listener.world.cell.BlockChangeListener
import com.tracel.platform.paper.listener.world.cell.BlockInteractListener
import com.tracel.platform.paper.listener.world.cell.NaturalChangeListener
import com.tracel.platform.paper.listener.world.cell.PistonListener
import com.tracel.platform.paper.listener.world.chronicle.ChronicleListener
import com.tracel.platform.paper.listener.world.chronicle.GenesisListener
import com.tracel.platform.paper.listener.world.chronicle.UnseenListener
import com.tracel.platform.paper.listener.world.entity.EntityLifecycleListener
import com.tracel.platform.paper.listener.world.entity.ExplosionListener
import com.tracel.platform.paper.listener.world.entity.RedstoneListener
import org.bukkit.plugin.Plugin
import kotlinx.coroutines.CoroutineScope

/**
 * What has to be logged in a world for a listener to hear of what happens there.
 */
internal typealias Logs = (LoggingSettings) -> Boolean

/**
 * Listener registration list.
 *
 * Vanilla commands are not here, see [listenToCommands].
 */
internal class Listeners(
    private val plugin: Plugin,
    private val scope: CoroutineScope,
    private val unit: UnitOfWork,
    private val logging: LoggingSettings,
    private val counters: Counters,
    private val repo: LotRepository,
    private val events: EventLog,
    private val chronicle: Chronicle,
    private val redstoneTriggers: RedstoneTrigger,
    private val whereabouts: EntityWhereabouts,
    private val groundWhereabouts: GroundWhereabouts,
    private val selfManagedSpawns: SpawnGuard,
    private val frozen: FreezeGuard,
    private val blockDrops: BlockDrop,
    private val hullDrops: HullDrop,
    private val inspectors: InspectorState,
    private val ignored: Ignored,
    private val unseen: UnseenChanges?,
    private val genesis: GenesisAudit?,
    private val differ: SnapshotDiffer,
    private val pending: PendingCaptures,
    private val blockReleases: BlockReleaseQueue,
    private val fluidFreeze: FluidFreeze,
    private val structureRestorer: StructureRestorer,
    private val rollbacks: RollbackFeature,
    private val scrubs: Scrubs,
    private val inspector: Inspector,
    private val restorer: MaterialRestorer,
    private val capture: EventCapture,
) {
    /**
     * Registers every listener the config leaves on; each hears only of worlds that log its kind.
     */
    fun register() {
        for ([listener, logs] in all()) {
            val handlers = registerObserved(listener, plugin) { event ->
                logs == null || logging.worlds.isEmpty() || event.world()?.let { logs(logging.at(it)) } != false
            }
            check(handlers > 0) {
                "${listener.javaClass.simpleName} is in Listeners.kt with no @Observes handler on it."
            }
        }
    }

    private fun all(): List<Pair<TracelListener, Logs?>> = buildList {
        fun hear(logs: Logs, listeners: () -> List<TracelListener>) {
            if (logging.anywhere(logs)) for (listener in listeners()) add(listener to logs)
        }

        fun always(listener: TracelListener) = add(listener to null)

        hear(LoggingSettings::blocks) { blockListeners() }
        if (logging.anywhere { it.blocks }) {
            always(
                ChronicleListener(
                    capture = capture,
                    scope = scope,
                    chronicle = chronicle,
                )
            )
        }
        unseen?.let {
            always(
                UnseenListener(
                    capture = capture,
                    plugin = plugin,
                    scope = scope,
                    unseen = it,
                )
            )
        }
        genesis?.let { always(GenesisListener(capture, it)) }
        hear(LoggingSettings::entities) { entityListeners() }
        hear(LoggingSettings::items) { itemListeners() }
        hear(LoggingSettings::events) { listOf(actorListener()) }
        sessionListeners().forEach(::always)
    }

    private fun actorListener(): TracelListener =
        ActorEventListener(
            capture = capture,
            logging = logging,
            counters = counters,
            events = events,
            ignored = ignored,
        )

    /**
     * Cells, and the items that go with placing and breaking them.
     */
    private fun blockListeners(): List<TracelListener> = listOf(
        BlockChangeListener(capture, redstoneTriggers),
        NaturalChangeListener(capture),
        BlockInteractListener(capture, differ),
        PistonListener(
            capture = capture,
            unit = unit,
            repo = repo,
            redstoneTriggers = redstoneTriggers,
        ),
        ExplosionListener(capture, redstoneTriggers),
        RedstoneListener(capture, redstoneTriggers),
        BlockListener(capture),
        ContainerListener(capture),
        HarvestListener(capture),
    )

    /**
     * Entity lifecycles, and what mobs carry and drop.
     */
    private fun entityListeners(): List<TracelListener> = listOf(
        EntityLifecycleListener(
            capture = capture,
            plugin = plugin,
            logging = logging,
            redstoneTriggers = redstoneTriggers,
            whereabouts = whereabouts,
        ),
        EntityCargoListener(
            capture = capture,
            redstoneTriggers = redstoneTriggers,
            blockDrops = blockDrops,
            hullDrops = hullDrops,
        ),
        DeathListener(capture),
    )

    /**
     * Lots moving between holders, apart from the blocks and mobs above.
     */
    private fun itemListeners(): List<TracelListener> = listOf(
        // Inventories
        InventoryClickListener(capture),
        HandMutationListener(capture, logging),
        CraftListener(
            capture = capture,
            frozen = frozen,
            differ = differ,
        ),
        WearListener(capture),

        // Machines
        HopperListener(capture, frozen),
        DispenseListener(
            capture = capture,
            redstoneTriggers = redstoneTriggers,
            frozen = frozen,
        ),
        CopperGolemListener(capture),
        JukeboxPlaylistListener(capture),
        SmeltListener(capture, frozen),

        // Items
        ItemEntityListener(
            capture = capture,
            redstoneTriggers = redstoneTriggers,
            groundWhereabouts = groundWhereabouts,
            selfManagedSpawns = selfManagedSpawns,
            frozen = frozen,
            blockDrops = blockDrops,
            hullDrops = hullDrops,
            blockReleases = blockReleases,
        ),
        ExperienceListener(
            capture = capture,
            groundWhereabouts = groundWhereabouts,
            selfManagedSpawns = selfManagedSpawns,
            frozen = frozen,
        ),
        ProjectileListener(
            capture = capture,
            groundWhereabouts = groundWhereabouts,
            blockDrops = blockDrops,
        ),
        LootCaptureListener(capture),

        // Recipes
        CauldronListener(capture),
        CompostListener(capture),
    )

    /**
     * The inspect wand, the scrub wheel, offline rollback
     * deliveries, snapshot eviction.
     *
     * Always on.
     */
    private fun sessionListeners(): List<TracelListener> = listOf(
        InspectListener(
            capture = capture,
            inspectors = inspectors,
            inspector = inspector,
        ),
        ScrubListener(capture, scrubs),
        PendingDeliveryListener(
            capture = capture,
            scope = scope,
            structureRestorer = structureRestorer,
            restorer = restorer,
        ),
        SnapshotEvictionListener(
            capture = capture,
            scope = scope,
            differ = differ,
            pending = pending,
        ),
        TickBoundaryListener(capture),
        FreezeGuardListener(capture, frozen),
        FluidFreezeListener(capture, fluidFreeze),
        WorldSaveListener(
            capture = capture,
            scope = scope,
            rollbacks = rollbacks,
        ),
    )
}
