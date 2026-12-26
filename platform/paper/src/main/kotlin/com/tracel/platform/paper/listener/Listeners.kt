package com.tracel.platform.paper.listener

import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.rollback.RollbackFeature
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.engine.store.Chronicle
import com.tracel.platform.common.capture.ActorLog
import com.tracel.platform.common.capture.EntityWrites
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.items.*
import com.tracel.platform.common.capture.material.SnapshotEviction
import com.tracel.platform.common.capture.material.drop.BlockDrop
import com.tracel.platform.common.capture.material.drop.BlockReleaseQueue
import com.tracel.platform.common.capture.material.drop.FramePop
import com.tracel.platform.common.capture.material.drop.HullDrop
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.lookup.Inspector
import com.tracel.platform.common.lookup.InspectorState
import com.tracel.platform.common.rollback.items.MaterialRestorer
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.scrub.Scrubs
import com.tracel.platform.common.shadow.GenesisAudit
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.game.capture.EntityCapture
import com.tracel.platform.paper.capture.Births
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.PaperCaptures
import com.tracel.platform.paper.capture.at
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
import com.tracel.platform.paper.listener.support.world
import com.tracel.platform.paper.listener.world.cell.BlockChangeListener
import com.tracel.platform.paper.listener.world.cell.BlockInteractListener
import com.tracel.platform.paper.listener.world.cell.FireListener
import com.tracel.platform.paper.listener.world.cell.NaturalChangeListener
import com.tracel.platform.paper.listener.world.cell.PistonListener
import com.tracel.platform.paper.listener.world.chronicle.ChronicleListener
import com.tracel.platform.paper.listener.world.chronicle.GenesisListener
import com.tracel.platform.paper.listener.world.chronicle.UnseenListener
import com.tracel.platform.paper.listener.world.entity.EntityBreaks
import com.tracel.platform.paper.listener.world.entity.EntityChangeListener
import com.tracel.platform.paper.listener.world.entity.EntityLifecycleListener
import com.tracel.platform.paper.listener.world.entity.ExplosionListener
import com.tracel.platform.paper.listener.world.entity.RedstoneListener
import com.tracel.platform.paper.server.bukkit
import com.tracel.platform.paper.server.items.isLedgered
import com.tracel.platform.paper.unseen.UnseenChanges
import kotlinx.coroutines.CoroutineScope
import org.bukkit.Bukkit
import org.bukkit.event.Event
import org.bukkit.plugin.Plugin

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
    private val repo: LotRepository,
    private val actors: ActorCapture,
    private val actorLog: ActorLog,
    private val chronicle: Chronicle,
    private val redstoneTriggers: RedstoneTrigger,
    private val whereabouts: EntityWhereabouts,
    private val groundWhereabouts: GroundWhereabouts,
    private val selfManagedSpawns: SpawnGuard,
    private val frozen: FreezeGuard,
    private val blockDrops: BlockDrop,
    private val hullDrops: HullDrop,
    private val inspectors: InspectorState,
    private val unseen: UnseenChanges?,
    private val genesis: GenesisAudit?,
    private val differ: SnapshotDiffer,
    private val pending: PaperCaptures,
    private val blockReleases: BlockReleaseQueue,
    private val fluidFreeze: FluidFreeze,
    private val structureRestorer: StructureRestorer,
    private val rollbacks: RollbackFeature,
    private val scrubs: Scrubs,
    private val inspector: Inspector,
    private val restorer: MaterialRestorer,
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val hulls: HullCapture,
    private val capture: EventCapture,
) {
    private val material = capture.material
    private val placed = PlacedCapture(material)
    private val hands = HandCapture(material, pending, differ)
    private val machines = MachineCapture(material, pending, redstoneTriggers)

    /**
     * Registers every listener the config leaves on; each hears only of worlds that log its kind.
     */
    fun register() {
        for ([listener, logs] in all()) {
            val handlers = registerObserved(listener, plugin) { logs == null || hears(it, logs) }
            check(handlers > 0) {
                "${listener.javaClass.simpleName} is in Listeners.kt with no @Observes handler on it."
            }
        }
    }

    private fun hears(event: Event, logs: Logs): Boolean =
        logging.worlds.isEmpty() || event.world()?.let { logs(logging.at(it)) } != false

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
        hear(LoggingSettings::events) { listOf(ActorEventListener(capture, actors, actorLog)) }
        sessionListeners().forEach(::always)
    }

    /**
     * Cells, and the items that go with placing and breaking them.
     */
    private fun blockListeners(): List<TracelListener> = listOf(
        BlockChangeListener(capture, redstoneTriggers),
        FireListener(capture, redstoneTriggers),
        NaturalChangeListener(capture),
        BlockInteractListener(capture, hands),
        PistonListener(
            capture = capture,
            pistons = PistonCapture(repo, pending),
            redstoneTriggers = redstoneTriggers,
        ),
        ExplosionListener(
            capture = capture,
            placed = placed,
            redstoneTriggers = redstoneTriggers,
        ),
        RedstoneListener(capture, redstoneTriggers),
        BlockListener(capture, placed),
        ContainerListener(capture, placed),
        HarvestListener(capture),
    )

    /**
     * Entity lifecycles, and what mobs carry and drop.
     */
    private fun entityListeners(): List<TracelListener> {
        val entities = EntityCapture(
            writes = EntityWrites(capture.shape.writes, whereabouts),
            logging = logging::at,
            triggers = redstoneTriggers,
            later = { entity, work -> pending.later(entity.bukkit, work = work) },
        )
        val births = Births(entities, pending, plugin.logger)
        EntityBreaks(
            capture = capture,
            entities = entities,
            hulls = hulls,
            triggers = redstoneTriggers,
        ).register(plugin) { hears(it, LoggingSettings::entities) }
        return listOf(
            EntityLifecycleListener(
                capture = capture,
                entities = entities,
                births = births,
                triggers = redstoneTriggers,
                whereabouts = whereabouts,
            ),
            EntityChangeListener(
                capture = capture,
                entities = entities,
                births = births,
                triggers = redstoneTriggers,
            ),
            EntityCargoListener(capture, hulls, redstoneTriggers),
            DeathListener(
                capture = capture,
                hands = hands,
                hulls = hulls,
            ),
        )
    }

    /**
     * Lots moving between holders, apart from the blocks and mobs above.
     */
    private fun itemListeners(): List<TracelListener> = listOf(
        // Inventories
        InventoryClickListener(capture, hands),
        HandMutationListener(
            capture = capture,
            hands = hands,
            logging = logging,
        ),
        CraftListener(
            capture = capture,
            hands = hands,
            machines = machines,
            frozen = frozen,
        ),
        WearListener(capture),

        // Machines
        HopperListener(
            capture = capture,
            machines = machines,
            frozen = frozen,
        ),
        DispenseListener(
            capture = capture,
            machines = machines,
            redstoneTriggers = redstoneTriggers,
            frozen = frozen,
        ),
        CopperGolemListener(capture, machines),
        JukeboxPlaylistListener(capture),
        SmeltListener(
            capture = capture,
            machines = machines,
            frozen = frozen,
        ),

        // Items
        groundListener(),
        ExperienceListener(
            capture = capture,
            orbs = OrbCapture(
                material = material,
                world = selfManagedWorld,
                spawns = selfManagedSpawns,
                whereabouts = groundWhereabouts,
            ),
            selfManagedSpawns = selfManagedSpawns,
            frozen = frozen,
        ),
        ProjectileListener(
            capture = capture,
            projectiles = ProjectileCapture(
                material = material,
                world = selfManagedWorld,
                whereabouts = groundWhereabouts,
                blockDrops = blockDrops,
            ),
        ),
        LootCaptureListener(capture, placed),

        // Recipes
        CauldronListener(capture),
        CompostListener(capture, machines),
    )

    private fun groundListener(): TracelListener {
        val framePops = FramePop()
        return ItemEntityListener(
            capture = capture,
            ground = GroundCapture(
                material = material,
                pending = pending,
                world = selfManagedWorld,
                spawns = selfManagedSpawns,
                whereabouts = groundWhereabouts,
                blockDrops = blockDrops,
                hullDrops = hullDrops,
                framePops = framePops,
                blockReleases = blockReleases,
                isLedgered = { Bukkit.getPlayer(it)?.isLedgered != false },
            ),
            framePops = framePops,
            redstoneTriggers = redstoneTriggers,
            selfManagedSpawns = selfManagedSpawns,
            frozen = frozen,
        )
    }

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
            eviction = SnapshotEviction(scope, differ, pending),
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
