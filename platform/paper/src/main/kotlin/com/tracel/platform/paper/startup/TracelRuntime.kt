package com.tracel.platform.paper.startup

import com.tracel.engine.common.io.logOf
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.WearCapture
import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.rollback.composer.RollbackComposer
import com.tracel.engine.rollback.foreign.apply.ForeignRestoration
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.engine.rollback.ledger.apply.RollbackWriter
import com.tracel.engine.rollback.ledger.undo.UndoLedger
import com.tracel.engine.rollback.ledger.undo.UndoWriter
import com.tracel.engine.rollback.signals.SignaledRollbacks
import com.tracel.engine.rollback.structure.StructureRestoration
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.platform.common.api.Capabilities
import com.tracel.platform.common.api.PlayerScrubbing
import com.tracel.platform.common.api.TracelAdmin
import com.tracel.platform.common.api.TracelAttribution
import com.tracel.platform.common.api.TracelBackend
import com.tracel.platform.common.api.TracelQuiet
import com.tracel.platform.common.api.TracelRollbacks
import com.tracel.platform.common.api.TracelWrites
import com.tracel.platform.common.api.addon.Extensions
import com.tracel.platform.common.api.history.ConfiguredLogging
import com.tracel.platform.common.api.history.HistoryRows
import com.tracel.platform.common.api.history.ItemNames
import com.tracel.platform.common.api.history.TracelReads
import com.tracel.platform.common.capture.ActorLog
import com.tracel.platform.common.capture.ActorWrites
import com.tracel.platform.common.capture.CaptureQueues
import com.tracel.platform.common.capture.EntityKinds
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.capture.WorldCapture
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.items.Experience
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.common.capture.material.LiveProjectile
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.drop.BlockDrop
import com.tracel.platform.common.capture.material.drop.BlockReleaseQueue
import com.tracel.platform.common.capture.material.drop.HullDrop
import com.tracel.platform.common.capture.material.drop.Spilling
import com.tracel.platform.common.capture.material.flow.ignoranceIsPermanent
import com.tracel.platform.common.command.DataCommand
import com.tracel.platform.common.command.LookupCommand
import com.tracel.platform.common.command.PresetCommand
import com.tracel.platform.common.command.RollbackCommand
import com.tracel.platform.common.command.ScrubCommand
import com.tracel.platform.common.command.developer.DeveloperBench
import com.tracel.platform.common.command.developerCommand
import com.tracel.platform.common.command.flag.builtInFlags
import com.tracel.platform.common.command.inspectCommand
import com.tracel.platform.common.command.lookup.Lookups
import com.tracel.platform.common.command.SeeCommand
import com.tracel.platform.common.command.nearCommand
import com.tracel.platform.common.command.preset.PresetStore
import com.tracel.platform.common.command.rollback.RollbackLimits
import com.tracel.platform.common.command.statusCommand
import com.tracel.platform.common.command.tpCommand
import com.tracel.platform.common.command.tree.Branch
import com.tracel.platform.common.command.tree.tracelTree
import com.tracel.platform.common.config.Settings
import com.tracel.platform.common.lifecycle.Background
import com.tracel.platform.common.lifecycle.Lifecycle
import com.tracel.platform.common.lookup.Inspector
import com.tracel.platform.common.lookup.InspectorState
import com.tracel.platform.common.lookup.PlayerInventories
import com.tracel.platform.common.lookup.Searches
import com.tracel.platform.common.maintenance.AutoPurge
import com.tracel.platform.common.maintenance.PurgeGate
import com.tracel.platform.common.maintenance.UpdateChecker
import com.tracel.platform.common.maintenance.Welcome
import com.tracel.platform.common.maintenance.setup.SetupState
import com.tracel.platform.common.maintenance.setup.SetupWizard
import com.tracel.platform.common.monitoring.DiskGuard
import com.tracel.platform.common.monitoring.StorageGuard
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.monitoring.WriteRate
import com.tracel.platform.common.rollback.ForeignRestorer
import com.tracel.platform.common.rollback.GameRules
import com.tracel.platform.common.rollback.NothingWeCanDo
import com.tracel.platform.common.rollback.PlayerRollbacks
import com.tracel.platform.common.rollback.RollbackCare
import com.tracel.platform.common.rollback.TracelLiveWorld
import com.tracel.platform.common.rollback.items.MaterialRestorer
import com.tracel.platform.common.rollback.preview.Ghosts
import com.tracel.platform.common.rollback.preview.PreviewWarmup
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.scrub.PlayerScrubs
import com.tracel.platform.common.scrub.Scrubs
import com.tracel.platform.common.server.Platform
import com.tracel.platform.common.server.Viewers
import com.tracel.platform.common.shadow.GenesisAudit
import com.tracel.platform.common.startup.backgroundFailures
import com.tracel.platform.common.startup.stopIfDies
import com.tracel.platform.common.tick.TickGovernor
import com.tracel.platform.common.util.text.tr
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.api.PaperHost
import com.tracel.platform.paper.capture.*
import com.tracel.platform.paper.capture.at
import com.tracel.platform.paper.command.CommandRules
import com.tracel.platform.paper.command.PaperServer
import com.tracel.platform.paper.command.PluginDesk
import com.tracel.platform.paper.command.clickable
import com.tracel.platform.paper.command.player
import com.tracel.platform.paper.command.showSetup
import com.tracel.platform.paper.command.teleport
import com.tracel.platform.paper.integration.coreprotect.CoreProtectMigration
import com.tracel.platform.paper.integration.coreprotect.source.CoreProtectLocator
import com.tracel.platform.paper.integration.luckperms.LuckPermsSupport
import com.tracel.platform.paper.integration.worldedit.WorldEditSupport
import com.tracel.platform.paper.listener.Listeners
import com.tracel.platform.paper.listener.registerObserved
import com.tracel.platform.paper.listener.session.ActorFactsListener
import com.tracel.platform.paper.listener.session.WelcomeListener
import com.tracel.platform.paper.listener.support.TrackedDrops
import com.tracel.platform.paper.listener.world.EntityKindListener
import com.tracel.platform.paper.live.PaperLiveServer
import com.tracel.platform.paper.server.PaperViewer
import com.tracel.platform.paper.server.handle
import com.tracel.platform.paper.server.items.pockets
import com.tracel.platform.paper.server.items.stock
import com.tracel.platform.paper.services.*
import com.tracel.platform.paper.services.TracelSchedulers
import com.tracel.platform.paper.unseen.ShadowLook
import com.tracel.platform.paper.unseen.UnseenChanges
import com.tracel.platform.paper.vanilla.CommandCapture
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.StoredCounters
import com.tracel.storage.admin.StoredForeignHistory
import com.tracel.storage.admin.StoredStoreAdmin
import com.tracel.storage.capture.CaptureDrainer
import com.tracel.storage.capture.CaptureGate
import com.tracel.storage.chrono.Chrono
import com.tracel.storage.chrono.ChronoLog
import com.tracel.storage.history.*
import com.tracel.storage.ledger.StoredItemForms
import com.tracel.storage.ledger.StoredLotRepository
import com.tracel.storage.ledger.StoredPendingDeliveries
import com.tracel.storage.ledger.StoredPendingWear
import com.tracel.storage.rollback.StoredForeignSteps
import com.tracel.storage.rollback.StoredHandouts
import com.tracel.storage.rollback.StoredLeases
import com.tracel.storage.rollback.StoredLedgerJournal
import com.tracel.storage.rollback.StoredRollbackJobs
import com.tracel.storage.world.StoredBlockNotes
import com.tracel.storage.world.StoredGroundPositions
import com.tracel.storage.world.StoredLiveEntities
import kotlinx.coroutines.*
import net.kyori.adventure.text.Component
import org.bukkit.Bukkit
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

private const val SIGNER = "Tracel"
private const val WHEREABOUTS_KEPT = 200_000
private const val WRITE_RATE_SAMPLE_MILLIS = 5_000L

/**
 * Everything `Tracel` is made of while it runs, put together in the order it depends on each other.
 *
 * [front] is what players and plugins see, and stops first, on the server's own thread.
 * What writes history is stopped by [close], off that thread.
 */
internal class TracelRuntime(
    private val plugin: TracelPlugin,
    private val platform: Platform,
    private val settings: Settings,
    private val setup: SetupState,
    private val storage: TracelStorage,
    private val forwardCompatible: Boolean,
) {
    private val version = platform.version
    private val logging = settings.logging

    // Storage
    private val chrono = Chrono.of(storage)
    private val entityKinds = EntityKinds().also { storage.interning.entityKinds = it }
    private val unit: UnitOfWork = storage
    private val counters = StoredCounters(storage)
    private val ledger = LotLedger(StoredLotRepository(storage, counters))
    private val log = StoredTransactionLog(storage)
    private val worldLog = StoredWorldLog(storage, chrono)
    private val wear = StoredWearLog(storage, counters)
    private val actors = StoredActorFacts(storage)
    private val events = StoredEventLog(storage)
    private val store = StoredStoreAdmin(storage, chrono)
    private val leases = StoredLeases(storage)
    private val jobs = StoredRollbackJobs(storage, settings.undoDepth)
    private val rolledRecords = StoredRolledRecords(storage)
    private val foreign = StoredForeignHistory(storage, worldLog, log, events, counters)
    private val foreignSteps = StoredForeignSteps(storage)
    private val itemForms = StoredItemForms(storage)
    private val containerSlots = StoredContainerSlotLog(storage, counters)
    private val pendingDeliveries = StoredPendingDeliveries(storage, counters)
    private val pendingWear = StoredPendingWear(storage, counters)

    // Threads
    private val schedulers = TracelSchedulers(plugin, storage.dispatcher)
    private val scope = CoroutineScope(SupervisorJob() + schedulers.async + platform.backgroundFailures())
    private val governor = TickGovernor(platform.ticks, settings.governor)

    // What listeners and rollbacks keep between events
    private val redstoneTriggers = RedstoneTrigger()
    private val whereabouts = EntityWhereabouts(capacity = WHEREABOUTS_KEPT)
    private val groundWhereabouts = GroundWhereabouts(StoredGroundPositions(storage))
    private val selfManagedSpawns = SpawnGuard()
    private val selfManagedWorld = SelfManagedWorldGuard()
    private val frozen = FreezeGuard()
    private val blockDrops = BlockDrop()
    private val hullDrops = HullDrop()
    private val inspectors = InspectorState()
    private val fluidFreeze = FluidFreeze()

    // Capture
    private val ignored = Ignored(logging, ::playerName)
    private val pending = PaperCaptures(plugin, platform.ticks, scope, unit)
    private val gate = CaptureGate(storage.ring)
    private val differ = SnapshotDiffer { holder ->
        ledger.totalsAt(holder).filterKeys { !Experience.isExperience(it) }.mapValues { it.value.raw }
    }
    private val recorder = Recorder(ledger, log, counters::nextTxnId, ignored, counters::nextSeq)
    private val wearCapture = WearCapture(ledger, recorder, wear)
    private val worldCapture = WorldRecorder(worldLog, counters::nextSeqRange)
    private val entityCapture = EntityCaptureQueue(worldCapture, unit, waits = { store.writesStopped != null })
    private val unseen = if (!logging.anywhere { it.blocks && it.unseen }) null else UnseenChanges.of(logOf<UnseenChanges>()) { handles ->
        UnseenChanges(
            scope = scope,
            unit = unit,
            governor = governor,
            logging = logging,
            selfManagedWorld = selfManagedWorld,
            ignored = ignored,
            worldCapture = worldCapture,
            pending = pending,
            handles = handles,
        )
    }
    private val live = PaperLiveServer(plugin, selfManagedWorld)
    private val genesis = if (!logging.anywhere { it.blocks && it.predates }) null else GenesisAudit.of(logOf<GenesisAudit>(), plugin.dataFolder.toPath().resolve("genesis")) { handles, genesis, audited ->
        GenesisAudit(
            logger = logOf<GenesisAudit>(),
            server = live,
            scope = scope,
            unit = unit,
            governor = governor,
            logging = { logging.at(it) },
            worldLog = worldLog,
            ignored = ignored,
            worldCapture = worldCapture,
            handles = handles,
            genesis = genesis,
            audited = audited,
        )
    }
    private val drops = TrackedDrops(groundWhereabouts, selfManagedSpawns)
    private val spills = Spilling(
        schedulers = schedulers,
        ticks = platform.ticks,
        unit = unit,
        ledger = ledger,
        differ = differ,
        recorder = recorder,
        pending = pending,
    )
    private val blockReleases = BlockReleaseQueue(
        unit = unit,
        ledger = ledger,
        blockDrops = blockDrops,
        differ = differ,
        recorder = recorder,
    )
    private val writes = WorldCapture(
        logging = { logging.at(it) },
        worldLog = worldLog,
        selfManagedWorld = selfManagedWorld,
        ignored = ignored,
        recorder = worldCapture,
        entities = entityCapture,
        pending = pending,
        gate = gate,
    )
    private val shape = ShapeCapture(
        writes = writes,
        selfManagedWorld = selfManagedWorld,
        unseen = unseen,
        pending = pending,
    )
    private val material = MaterialCapture(
        scope = scope,
        ticks = platform.ticks,
        unit = unit,
        ledger = ledger,
        wear = wear,
        containerSlots = containerSlots,
        ignored = ignored,
        differ = differ,
        recorder = recorder,
        wearCapture = wearCapture,
        pending = pending,
        gate = gate,
        blockReleases = blockReleases,
        spills = spills,
    )
    private val hulls = HullCapture(
        material = material,
        world = selfManagedWorld,
        triggers = redstoneTriggers,
        blockDrops = blockDrops,
        hullDrops = hullDrops,
    )
    private val drainer = captureDrainer(storage, recorder, worldCapture, worldLog, counters)
    private val actorLog = ActorLog(
        logging = logging::at,
        counters = counters,
        events = events,
        ignored = ignored,
        pending = pending,
    )
    private val captures = CaptureQueues(
        scope = scope,
        pending = pending,
        entities = entityCapture,
        releases = blockReleases,
        itemForms = itemForms,
        ground = groundWhereabouts,
        actors = actorLog,
        drain = drainer::drainThrough,
        startDrain = drainer::start,
        watch = platform::stopIfDies,
    )

    // Rollbacks
    private val rollback = RollbackLedger(
        ledger = ledger,
        leases = leases,
        writer = RollbackWriter(
            ledger = ledger,
            log = log,
            journal = StoredLedgerJournal.forRollback(storage),
            nextTxnId = counters::nextTxnId,
            nextSeq = counters::nextSeq,
        ),
    )
    private val journal = StoredLedgerJournal.forUndo(storage)
    private val undo = UndoLedger(
        jobs = jobs,
        ledger = ledger,
        leases = leases,
        journal = journal,
        writer = UndoWriter(
            ledger = ledger,
            log = log,
            journal = journal,
            nextTxnId = counters::nextTxnId,
            nextSeq = counters::nextSeq,
        ),
    )
    private val restorer = MaterialRestorer(
        server = live,
        schedulers = schedulers,
        governor = governor,
        unit = unit,
        ledger = ledger,
        handouts = StoredHandouts(storage),
        containerSlots = containerSlots,
        whereabouts = whereabouts,
        groundWhereabouts = groundWhereabouts,
        written = selfManagedWorld,
        spawns = selfManagedSpawns,
        differ = differ,
        scope = scope,
        frozen = frozen,
        recorder = recorder,
        pendingDeliveries = pendingDeliveries,
        pendingWear = pendingWear,
        wear = wear,
        jobs = jobs,
        itemForms = itemForms,
    )
    private val restoration = restorer.restoration
    private val structureRestorer = StructureRestorer(
        server = live,
        schedulers = schedulers,
        scope = scope,
        governor = governor,
        whereabouts = whereabouts,
        spawns = selfManagedSpawns,
        written = selfManagedWorld,
        fluidFreeze = fluidFreeze,
    )
    private val itemNames = ItemNames(unit, log, itemForms)
    private val foreignRestorer = ForeignRestorer(
        unit = unit,
        events = events,
        itemNames = itemNames,
        extensions = Extensions.live,
    )
    private val rollbacks = SignaledRollbacks(
        ForeignRestoration(
            world = foreignRestorer,
            steps = foreignSteps,
            rolledRecords = rolledRecords,
            scope = scope,
            inner = RollbackComposer(
                scope = scope,
                ledger = ledger,
                log = log,
                worldLog = worldLog,
                foreign = foreign,
                counters = counters,
                jobs = jobs,
                rolledRecords = rolledRecords,
                journal = journal,
                rollbackLedger = rollback,
                undoLedger = undo,
                structure = StructureRestoration(structureRestorer),
                material = restoration,
                census = restoration,
                live = TracelLiveWorld(whereabouts, frozen, captures),
                rules = GameRules,
                origin = genesis?.origin(),
            ),
        ),
        Extensions.live.rollbacks,
    )
    private val warmup = PreviewWarmup(structureRestorer, restoration)
    private val limits = RollbackLimits(settings.entityRestoreLimit, settings.blockConfirmLimit)

    // Upkeep
    private val purging = AtomicBoolean(false)
    private val purgeGate = PurgeGate { rollbacks.slot.isBusy }
    private val autoPurge = AutoPurge(
        store = store,
        gate = purgeGate,
        purging = purging,
        scope = scope,
        logger = logOf<AutoPurge>(),
        settings = settings.autoPurge,
        flushCapture = captures::flush,
    )
    private val writeRate = WriteRate(total = { counters.seqIssued })
    private val worldEdit = WorldEditSupport(
        plugin = plugin,
        logging = logging,
        pending = pending,
        shape = shape,
        material = material,
    )

    // API
    private val care = RollbackCare(
        logger = logOf<RollbackCare>(),
        scope = scope,
        schedulers = schedulers,
        leases = leases,
        rollbacks = rollbacks,
    )

    private val viewers = Viewers { id -> Bukkit.getPlayer(id)?.let { PaperViewer(plugin, it) } }
    private val scrubs = Scrubs(viewers, ::playerName)
    private val capabilities = Capabilities(
        rollbacks = { signer, alive -> rollbacksFor(HolderId.Plugin(signer), alive) },
        attribution = { signer, alive ->
            TracelAttribution(
                server = live,
                schedulers = schedulers,
                counters = counters,
                events = events,
                selfManagedWorld = selfManagedWorld,
                pending = pending,
                blocks = shape::edits,
                material = material,
                signer = signer,
                alive = alive,
            )
        },
        admin = ::adminFor,
        quiet = { alive -> TracelQuiet(selfManagedWorld, alive) { unseen?.quiet() } },
        scrubbing = { reads, alive -> PlayerScrubbing(viewers, scrubs, reads, alive) },
        logging = ConfiguredLogging(logging, ignored, PaperServer::worldName),
    )
    private val rows = HistoryRows(
        log = log,
        worldLog = worldLog,
        events = events,
        rolledRecords = rolledRecords,
        itemNames = itemNames,
    )
    private val reads = readsFor { true }
    private val backend = TracelBackend(
        scope = scope,
        logger = logOf<TracelBackend>(),
        host = PaperHost(plugin),
        access = settings.api,
        capabilities = capabilities,
        reads = ::readsFor,
        writes = ::writesFor,
    )
    private val metrics = TracelMetrics(
        plugin = plugin,
        settings = settings,
        autoPurge = autoPurge,
        worldEdit = worldEdit,
        store = store,
        counters = counters,
        writeRate = writeRate,
        entityCapture = entityCapture,
        forwardCompatible = forwardCompatible,
    )

    // Commands
    private val admin = adminFor(SIGNER) { true }
    private val presets = PresetStore(platform.folder.resolve("presets.toml")) { version ->
        plugin.logger.info("Updated presets.toml to version $version.")
    }
    private val tune = NothingWeCanDo(::clickable, schedulers::onPlayer)
    private val look = ShadowLook(unseen, genesis)
    private val searches = Searches(
        scope = scope,
        look = look,
        reads = reads,
        paste = settings.paste,
    )
    private val lookups = Lookups(searches, presets, PaperServer)
    private val inspector = Inspector(
        searches = searches,
        look = look,
        inspectors = inspectors,
    )
    private val rollbackCommand = RollbackCommand(
        scope = scope,
        desk = PlayerRollbacks({ player -> rollbacksFor(player) { true } }, Ghosts(viewers)),
        limits = { limits },
        presets = presets,
        server = PaperServer,
        nothing = ::nothing,
    )
    private val scrub = ScrubCommand(
        scope = scope,
        desk = PlayerScrubs(scrubs, PlayerScrubbing(viewers, scrubs, reads)),
        presets = presets,
        server = PaperServer,
    )
    private val seeing = SeeCommand(
        scope = scope,
        desk = PlayerInventories(
            ledger = ledger,
            log = log,
            itemForms = itemForms,
            captures = captures,
            server = live,
            viewers = viewers,
            reads = material.reads,
            logging = logging::at,
            pocketsOf = { Bukkit.getPlayer(it)?.pockets(pending) },
            stashOf = { Bukkit.getPlayer(it)?.enderChest?.stock() },
        ),
        server = PaperServer,
    )
    private val data = DataCommand(scope, admin, PaperServer)
    private val status = statusCommand(scope, admin::status, version)
    private val bench = DeveloperBench(scope, store, captures)

    // The queues come before the listeners that fill them
    private val back = Lifecycle(
        logOf<Lifecycle>(),
        Background(scope),
        captures,
        care,
        autoPurge,
        worldEdit,
        LuckPermsSupport(plugin),
    )

    /**
     * `/tracel`, as it is while this runs.
     */
    val commands: Branch = tracelTree(
        branches = listOf(
            LookupCommand(lookups).branch,
            nearCommand(lookups),
            seeing.branch,
            seeing.peek,
            inspectCommand(inspector::toggle),
            tpCommand(::teleport),
            rollbackCommand.branch,
            scrub.branch,
            PresetCommand(presets, PaperServer, ::nothing).branch,
            status,
            data.branch,
            developerCommand(PluginDesk(plugin, bench)),
        ),
        version = version,
        authors = platform.authors,
    )

    val commandCapture = CommandCapture(
        logging = logging,
        selfManagedWorld = selfManagedWorld,
        pending = pending,
        shape = shape,
        material = material,
        hulls = hulls,
        drops = drops,
    )

    val front = Lifecycle(logOf<Lifecycle>(), scrubs, metrics, backend)

    /**
     * From here on history is written.
     */
    fun start() {
        LecternPages.open(StoredBlockNotes(storage))
        LiveProjectile.open(StoredLiveEntities(storage))
        Extensions.live.reservedFlags = builtInFlags()
        back.start()
        listen()
        watch()
    }

    /**
     * Stops writing history, and waits [timeoutMillis] at most for what is under way.
     *
     * Says whether everything made it.
     */
    fun close(timeoutMillis: Long): Boolean = store.closeAfter(timeoutMillis) { back.stop() }

    private fun rollbacksFor(by: HolderId?, alive: () -> Boolean) = TracelRollbacks(
        unit = unit,
        jobs = jobs,
        rolledRecords = rolledRecords,
        rollbacks = rollbacks,
        warmup = warmup,
        purgeGate = purgeGate,
        limits = limits,
        recovered = care.recovered,
        by = by,
        alive = alive,
    )

    private fun adminFor(signer: String, alive: () -> Boolean) = TracelAdmin(
        platform = platform,
        store = store,
        differ = differ,
        captures = captures,
        slot = rollbacks.slot,
        purgeGate = purgeGate,
        purging = purging,
        autoPurge = autoPurge,
        writeRate = writeRate,
        exportDirectory = platform.database.resolve("exports"),
        forwardCompatible = forwardCompatible,
        locks = settings.store.locks,
        signer = signer,
        alive = alive,
        migration = { claim, release ->
            CoreProtectMigration(
                plugin = plugin,
                foreign = foreign,
                purgeGate = purgeGate,
                signer = signer,
                alive = alive,
                claim = claim,
                release = release,
            )
        },
    )

    private fun readsFor(open: () -> Boolean) = TracelReads(
        itemForms = itemForms,
        actors = actors,
        captures = captures,
        rows = rows,
        open = open,
    )

    private fun writesFor(running: () -> Boolean) = TracelWrites(
        server = live,
        scope = scope,
        rolledRecords = rolledRecords,
        foreignSteps = foreignSteps,
        pending = pending,
        blocks = shape::edits,
        material = material,
        pockets = { id -> Bukkit.getPlayer(id)?.pockets(pending) },
        foreignRestorer = foreignRestorer,
        capabilities = capabilities,
        extensions = Extensions.live,
        running = running,
    )

    private fun listen() {
        val capture = EventCapture(
            shape = shape,
            material = material,
            pending = pending,
            drops = drops,
            selfManagedWorld = selfManagedWorld,
        )
        val players = ActorCapture(
            log = actorLog,
            logging = logging::at,
            facts = actors,
            writes = ActorWrites(scope),
        )
        platform.ticks.every { players.follow(Bukkit.getServer().handle.playerList.players) }
        Listeners(
            plugin = plugin,
            scope = scope,
            unit = unit,
            logging = logging,
            repo = ledger,
            actors = players,
            actorLog = actorLog,
            chronicle = ChronoLog(storage, chrono),
            redstoneTriggers = redstoneTriggers,
            whereabouts = whereabouts,
            groundWhereabouts = groundWhereabouts,
            selfManagedSpawns = selfManagedSpawns,
            frozen = frozen,
            blockDrops = blockDrops,
            hullDrops = hullDrops,
            inspectors = inspectors,
            unseen = unseen,
            genesis = genesis,
            differ = differ,
            pending = pending,
            blockReleases = blockReleases,
            fluidFreeze = fluidFreeze,
            structureRestorer = structureRestorer,
            rollbacks = rollbacks,
            scrubs = scrubs,
            inspector = inspector,
            restorer = restorer,
            selfManagedWorld = selfManagedWorld,
            hulls = hulls,
            capture = capture,
        ).register()

        registerObserved(CommandRules { commands }, plugin)
        registerObserved(EntityKindListener(entityKinds), plugin)
        // For a server that was reloaded under them
        for (player in Bukkit.getOnlinePlayers()) players.mode(player.handle)
        registerObserved(ActorFactsListener(players), plugin)
        registerObserved(WelcomeListener(welcome()), plugin)
    }

    private fun welcome() = Welcome(
        version = version,
        updates = if (settings.updates.check) UpdateChecker(version, logOf<UpdateChecker>(), scope).also { it.start() } else null,
        setup = SetupWizard(
            folder = platform.folder,
            logging = logging,
            autoPurge = autoPurge,
            limits = limits,
            state = setup,
            show = { caller, screen -> showSetup(plugin, caller, screen) },
            found = { CoreProtectLocator.find(platform.folder.toAbsolutePath().parent) != null },
            migrate = data::migrate,
        ),
        later = { caller, ticks, work -> caller.player?.scheduler?.runDelayed(plugin, { work() }, null, ticks) },
    )

    private fun watch() {
        DiskGuard.start(platform, scope)
        StorageGuard.start(platform, scope, store, entityCapture)
        scope.launch {
            while (isActive) {
                writeRate.sample()
                Telemetry.backlog(store.capture.backlog)
                delay(WRITE_RATE_SAMPLE_MILLIS.milliseconds)
            }
        }
    }

    // There's nothing we can do
    private fun nothing(): Component = tune.on(tr("common.nothing"))
}

private fun playerName(uuid: UUID): String? = Bukkit.getPlayer(uuid)?.name ?: Bukkit.getOfflinePlayer(uuid).name

// Takes what the capture ring holds to the ledger and the logs
private fun captureDrainer(
    storage: TracelStorage,
    recorder: Recorder,
    worldCapture: WorldRecorder,
    worldLog: StoredWorldLog,
    counters: StoredCounters,
) = CaptureDrainer(
    storage = storage,
    ring = storage.ring,
    interning = storage.interning,
    sink = { deed, deltas -> recorder.record(deed, deltas, ::ignoranceIsPermanent) },
    releaseSink = { deed, from, to -> recorder.empty(deed, from, to) },
    worldSink = { edits -> worldCapture.record(edits) },
    rawWorldSink = { raw -> worldLog.appendRaw(raw, counters::nextSeqRange) },
)
