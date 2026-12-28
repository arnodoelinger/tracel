package com.tracel.platform.mod.startup

import com.tracel.engine.common.io.logOf
import com.tracel.api.admin.Admin
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.WearCapture
import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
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
import com.tracel.platform.common.capture.EntityWrites
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.WorldCapture
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.items.Experience
import com.tracel.platform.common.capture.items.GroundCapture
import com.tracel.platform.common.capture.items.HandCapture
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.capture.items.MachineCapture
import com.tracel.platform.common.capture.items.OrbCapture
import com.tracel.platform.common.capture.items.PistonCapture
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.items.ProjectileCapture
import com.tracel.platform.common.capture.material.LecternPages
import com.tracel.platform.common.capture.material.LiveProjectile
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.SnapshotEviction
import com.tracel.platform.common.capture.material.drop.BlockDrop
import com.tracel.platform.common.capture.material.drop.BlockReleaseQueue
import com.tracel.platform.common.capture.material.drop.FramePop
import com.tracel.platform.common.capture.material.drop.HullDrop
import com.tracel.platform.common.capture.material.drop.Spilling
import com.tracel.platform.common.capture.material.flow.ignoranceIsPermanent
import com.tracel.platform.common.command.developer.DeveloperBench
import com.tracel.platform.common.command.flag.builtInFlags
import com.tracel.platform.common.command.inventory.InventoryDesk
import com.tracel.platform.common.command.rollback.RollbackDesk
import com.tracel.platform.common.command.rollback.RollbackLimits
import com.tracel.platform.common.command.scrub.ScrubDesk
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
import com.tracel.platform.common.maintenance.setup.SetupWizard
import com.tracel.platform.common.monitoring.DiskGuard
import com.tracel.platform.common.monitoring.StorageGuard
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.monitoring.WriteRate
import com.tracel.platform.common.rollback.ForeignRestorer
import com.tracel.platform.common.rollback.GameRules
import com.tracel.platform.common.rollback.PlayerRollbacks
import com.tracel.platform.common.rollback.RollbackCare
import com.tracel.platform.common.rollback.TracelLiveWorld
import com.tracel.platform.common.rollback.items.MaterialRestorer
import com.tracel.platform.common.rollback.preview.Ghosts
import com.tracel.platform.common.rollback.preview.PreviewWarmup
import com.tracel.platform.common.rollback.structure.StructureRestorer
import com.tracel.platform.common.scrub.PlayerScrubs
import com.tracel.platform.common.scrub.Scrubs
import com.tracel.platform.common.server.Viewers
import com.tracel.platform.common.shadow.GenesisAudit
import com.tracel.platform.common.shadow.GenesisLook
import com.tracel.platform.common.startup.Opening
import com.tracel.platform.common.startup.backgroundFailures
import com.tracel.platform.common.startup.prepare
import com.tracel.platform.common.startup.stopIfDies
import com.tracel.platform.common.tick.TickGovernor
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.game.blame.cell
import com.tracel.platform.game.capture.ActorCapture
import com.tracel.platform.game.capture.EntityCapture
import com.tracel.platform.game.host
import com.tracel.platform.game.item.stock
import com.tracel.platform.mod.capture.block.BlockCapture
import com.tracel.platform.mod.capture.block.Journal
import com.tracel.platform.mod.capture.entity.EntityTurns
import com.tracel.platform.mod.capture.items.ItemCapture
import com.tracel.platform.mod.capture.items.OwnDrops
import com.tracel.platform.mod.command.InspectWatch
import com.tracel.platform.mod.command.ModCaller
import com.tracel.platform.mod.command.ModServer
import com.tracel.platform.mod.command.SetupDialogs
import com.tracel.platform.mod.live.ModLiveServer
import com.tracel.platform.mod.loader.LOADER
import com.tracel.platform.mod.server.ModHost
import com.tracel.platform.mod.server.ModPlatform
import com.tracel.platform.mod.server.ModSchedulers
import com.tracel.platform.mod.server.ModTicks
import com.tracel.platform.mod.server.ModViewer
import com.tracel.platform.mod.server.items.isLedgered
import com.tracel.platform.mod.watch.ActorWatch
import com.tracel.platform.mod.watch.BlockWatch
import com.tracel.platform.mod.watch.EntityWatch
import com.tracel.platform.mod.watch.ItemWatch
import com.tracel.platform.mod.watch.PlayerWatch
import com.tracel.platform.mod.watch.RollbackWatch
import com.tracel.platform.mod.watch.WorldWatch
import com.tracel.storage.TracelStorage
import com.tracel.storage.admin.InterruptedImport
import com.tracel.storage.admin.StoredCounters
import com.tracel.storage.admin.StoredForeignHistory
import com.tracel.storage.admin.StoredStoreAdmin
import com.tracel.storage.capture.CaptureDrainer
import com.tracel.storage.capture.CaptureGate
import com.tracel.storage.chrono.Chrono
import com.tracel.storage.chrono.ChronoLog
import com.tracel.storage.format.StoreFormat
import com.tracel.storage.history.StoredActorFacts
import com.tracel.storage.history.StoredContainerSlotLog
import com.tracel.storage.history.StoredEventLog
import com.tracel.storage.history.StoredRolledRecords
import com.tracel.storage.history.StoredTransactionLog
import com.tracel.storage.history.StoredWearLog
import com.tracel.storage.history.StoredWorldLog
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
import net.minecraft.server.MinecraftServer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

private const val WRITE_RATE_SAMPLE_MILLIS = 5_000L
private const val WHEREABOUTS_KEPT = 65_536

/**
 * Opens the history and puts `Tracel` together. Throws if the server must not run with it.
 */
internal fun enableTracel(server: MinecraftServer, platform: ModPlatform): ModRuntime {
    val opening = platform.prepare()
    val storage = TracelStorage.open(platform.database, opening.settings.store)
    InterruptedImport.pending(storage)?.let { pending ->
        platform.logger.info("Finishing the import of ${pending.file}, which was cut short.")
        InterruptedImport.resume(storage)
        platform.logger.info("Import finished.")
    }
    val outcome = StoreFormat.ensure(storage)
    if (outcome.migrated) platform.logger.info("Migrated the database from format ${outcome.from} to ${outcome.to}.")

    val runtime = ModRuntime(
        server = server,
        platform = platform,
        opening = opening,
        storage = storage,
    )
    runtime.start()
    platform.logger.info("Tracel ${platform.version} enabled.")
    return runtime
}

/**
 * Everything `Tracel` is made of while a server runs, put together in the order it depends
 * on each other.
 */
internal class ModRuntime(
    private val server: MinecraftServer,
    private val platform: ModPlatform,
    private val opening: Opening,
    private val storage: TracelStorage,
) {
    private val settings = opening.settings

    // Storage
    private val chrono = Chrono.of(storage)
    private val entityKinds = EntityKinds().also { storage.interning.entityKinds = it }
    private val unit: UnitOfWork = storage
    private val counters = StoredCounters(storage)
    private val ledger = LotLedger(StoredLotRepository(storage, counters))
    private val log = StoredTransactionLog(storage)
    private val worldLog = StoredWorldLog(storage, chrono)
    private val wear = StoredWearLog(storage, counters)
    private val containerSlots = StoredContainerSlotLog(storage, counters)
    private val actors = StoredActorFacts(storage)
    private val events = StoredEventLog(storage)
    private val store = StoredStoreAdmin(storage, chrono)
    private val leases = StoredLeases(storage)
    private val jobs = StoredRollbackJobs(storage, settings.undoDepth)
    private val rolledRecords = StoredRolledRecords(storage)
    private val foreign = StoredForeignHistory(storage, worldLog, log, events, counters)
    private val foreignSteps = StoredForeignSteps(storage)
    private val itemForms = StoredItemForms(storage)
    private val pendingDeliveries = StoredPendingDeliveries(storage, counters)
    private val pendingWear = StoredPendingWear(storage, counters)

    // Threads
    private val schedulers = ModSchedulers(server, storage.dispatcher)
    private val scope = newScope()

    // The drain is the last thing to stop
    private val writing = newScope()
    private val governor = TickGovernor(platform.ticks, settings.governor)

    // What events and rollbacks keep between them
    private val triggers = RedstoneTrigger()
    private val whereabouts = EntityWhereabouts(capacity = WHEREABOUTS_KEPT)
    private val groundWhereabouts = GroundWhereabouts(StoredGroundPositions(storage))
    private val selfManagedSpawns = SpawnGuard()
    private val selfManagedWorld = SelfManagedWorldGuard()
    private val frozen = FreezeGuard()
    private val fluidFreeze = FluidFreeze()
    private val blockDrops = BlockDrop()
    private val hullDrops = HullDrop()

    // Capture
    private val ignored = Ignored(settings.logging, platform.game::playerName)
    private val pending = PendingCaptures(platform.ticks, scope, unit)
    private val gate = CaptureGate(storage.ring)
    private val differ = SnapshotDiffer { holder ->
        ledger.totalsAt(holder).filterKeys { !Experience.isExperience(it) }.mapValues { it.value.raw }
    }
    private val recorder = Recorder(ledger, log, counters::nextTxnId, ignored, counters::nextSeq)
    private val worldCapture = WorldRecorder(worldLog, counters::nextSeqRange)
    private val entityCapture = EntityCaptureQueue(worldCapture, unit, waits = { store.writesStopped != null })
    private val blockReleases = BlockReleaseQueue(
        unit = unit,
        ledger = ledger,
        blockDrops = blockDrops,
        differ = differ,
        recorder = recorder,
    )
    private val drainer = CaptureDrainer(
        storage = storage,
        ring = storage.ring,
        interning = storage.interning,
        sink = { deed, deltas -> recorder.record(deed, deltas, ::ignoranceIsPermanent) },
        releaseSink = { deed, from, to -> recorder.empty(deed, from, to) },
        worldSink = { edits -> worldCapture.record(edits) },
        rawWorldSink = { raw -> worldLog.appendRaw(raw, counters::nextSeqRange) },
    )
    private val actorLog = ActorLog(
        logging = ::loggingAt,
        counters = counters,
        events = events,
        ignored = ignored,
        pending = pending,
    )
    private val captures = CaptureQueues(
        scope = writing,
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
    private val writes = WorldCapture(
        logging = ::loggingAt,
        worldLog = worldLog,
        selfManagedWorld = selfManagedWorld,
        ignored = ignored,
        recorder = worldCapture,
        entities = entityCapture,
        pending = pending,
        gate = gate,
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
        wearCapture = WearCapture(ledger, recorder, wear),
        pending = pending,
        gate = gate,
        blockReleases = blockReleases,
        spills = Spilling(
            schedulers = schedulers,
            ticks = platform.ticks,
            unit = unit,
            ledger = ledger,
            differ = differ,
            recorder = recorder,
            pending = pending,
        ),
    )
    private val blocks = BlockCapture(writes, Journal(writes, pending))
    private val entities = EntityTurns(
        capture = EntityCapture(
            writes = EntityWrites(writes, whereabouts),
            logging = ::loggingAt,
            triggers = triggers,
            later = { entity, work -> pending.later(entity.cell, work = work) },
        ),
        triggers = triggers,
        whereabouts = whereabouts,
        kinds = entityKinds,
    )
    private val items = ItemCapture(
        material = material,
        hands = HandCapture(material, pending, differ),
        ground = GroundCapture(
            material = material,
            pending = pending,
            world = selfManagedWorld,
            spawns = selfManagedSpawns,
            whereabouts = groundWhereabouts,
            blockDrops = blockDrops,
            hullDrops = hullDrops,
            framePops = FramePop(),
            blockReleases = blockReleases,
            isLedgered = { server.playerList.getPlayer(it)?.isLedgered != false },
        ),
        orbs = OrbCapture(
            material = material,
            world = selfManagedWorld,
            spawns = selfManagedSpawns,
            whereabouts = groundWhereabouts,
        ),
        projectiles = ProjectileCapture(
            material = material,
            world = selfManagedWorld,
            whereabouts = groundWhereabouts,
            blockDrops = blockDrops,
        ),
        hulls = HullCapture(
            material = material,
            world = selfManagedWorld,
            triggers = triggers,
            blockDrops = blockDrops,
            hullDrops = hullDrops,
        ),
        placed = PlacedCapture(material),
        machines = MachineCapture(material, pending),
        pistons = PistonCapture(ledger, pending),
        spawns = selfManagedSpawns,
        eviction = SnapshotEviction(scope, differ, pending),
        drops = OwnDrops(groundWhereabouts, selfManagedSpawns),
        world = selfManagedWorld,
        logging = ::loggingAt,
        pending = pending,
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
    private val live = ModLiveServer(server, selfManagedWorld)
    private val genesis = if (!settings.logging.anywhere { (val blocks, val predates) -> blocks && predates }) null
    else GenesisAudit.of(logOf<GenesisAudit>(), ModPlatform.path.resolve("genesis")) { handles, genesis, audited ->
        GenesisAudit(
            logger = logOf<GenesisAudit>(),
            server = live,
            scope = scope,
            unit = unit,
            governor = governor,
            logging = ::loggingAt,
            worldLog = worldLog,
            ignored = ignored,
            worldCapture = worldCapture,
            handles = handles,
            genesis = genesis,
            audited = audited,
        )
    }?.also { it.start() }
    private val look = GenesisLook(genesis)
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

    // API
    private val care = RollbackCare(
        logger = logOf<RollbackCare>(),
        scope = scope,
        schedulers = schedulers,
        leases = leases,
        rollbacks = rollbacks,
    )

    private val rows = HistoryRows(
        log = log,
        worldLog = worldLog,
        events = events,
        rolledRecords = rolledRecords,
        itemNames = itemNames,
    )
    private val viewers = Viewers { id -> server.playerList.getPlayer(id)?.let(::ModViewer) }
    private val scrubs = Scrubs(viewers, platform.game::playerName)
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
                blocks = writes::edits,
                material = material,
                signer = signer,
                alive = alive,
            )
        },
        admin = ::adminFor,
        quiet = { alive -> TracelQuiet(selfManagedWorld, alive) },
        scrubbing = { reads, alive -> PlayerScrubbing(viewers, scrubs, reads, alive) },
        logging = ConfiguredLogging(settings.logging, ignored) { world -> gameServer.worldName(world) },
    )
    private val backend = TracelBackend(
        scope = scope,
        logger = logOf<TracelBackend>(),
        host = LOADER.mods,
        access = settings.api,
        capabilities = capabilities,
        reads = ::readsFor,
        writes = ::writesFor,
    )

    // The API goes first, then what works in the background
    private val back = Lifecycle(logOf<Lifecycle>(), Background(scope), care, autoPurge)
    private val front = Lifecycle(logOf<Lifecycle>(), scrubs, backend)

    val gameServer: ModServer = ModServer(server)
    val limits: RollbackLimits = RollbackLimits(settings.entityRestoreLimit, settings.blockConfirmLimit)
    val rollbackDesk: RollbackDesk = PlayerRollbacks({ player -> rollbacksFor(player) { true } }, Ghosts(viewers))
    val inventoryDesk: InventoryDesk = PlayerInventories(
        ledger = ledger,
        log = log,
        itemForms = itemForms,
        captures = captures,
        server = live,
        viewers = viewers,
        reads = material.reads,
        logging = ::loggingAt,
        pocketsOf = { id -> server.playerList.getPlayer(id)?.let(items::pockets) },
        stashOf = { id -> server.playerList.getPlayer(id)?.enderChestInventory?.stock(id) },
    )
    val scrubDesk: ScrubDesk = PlayerScrubs(scrubs, PlayerScrubbing(viewers, scrubs, readsFor { true }))

    val searches: Searches = Searches(
        scope = scope,
        look = look,
        reads = readsFor { true },
        paste = settings.paste,
    )
    val inspecting: InspectWatch.Inspecting

    private val actorCapture: ActorCapture = ActorCapture(
        log = actorLog,
        logging = ::loggingAt,
        facts = actors,
        writes = ActorWrites(scope),
    )

    val admin: Admin = adminFor("Tracel") { true }
    val bench: DeveloperBench = DeveloperBench(scope, store, captures)

    private val welcome: Welcome = Welcome(
        version = platform.version,
        updates = if (settings.updates.check) UpdateChecker(platform.version, logOf<UpdateChecker>(), scope).also { it.start() } else null,
        setup = SetupWizard(
            folder = platform.folder,
            logging = settings.logging,
            autoPurge = autoPurge,
            limits = limits,
            state = opening.setup,
            show = SetupDialogs::show,
        ),
        later = { caller, ticks, work ->
            ModTicks.after(ticks) { if ((caller as ModCaller).player?.hasDisconnected() == false) work() }
        },
    )

    init {
        val state = InspectorState()
        val inspector = Inspector(
            searches = searches,
            look = look,
            inspectors = state,
        )
        inspecting = InspectWatch.Inspecting(state, inspector)
    }

    /**
     * From here on history is written.
     */
    fun start() {
        host = ModHost(server)
        LecternPages.open(StoredBlockNotes(storage))
        LiveProjectile.open(StoredLiveEntities(storage))
        captures.start()
        ItemWatch.live = items
        BlockWatch.live = BlockWatch.Watching(blocks, triggers)
        EntityWatch.live = EntityWatch.Watching(entities, actorCapture)
        ActorWatch.live = actorCapture
        InspectWatch.live = inspecting
        PlayerWatch.live = PlayerWatch.Watching(actorCapture, items, welcome)
        WorldWatch.live = WorldWatch.Watching(
            scope = scope,
            chronicle = ChronoLog(storage, chrono),
            genesis = genesis,
            entities = entities,
            items = items,
        )
        RollbackWatch.live = RollbackWatch.Watching(
            scope = scope,
            frozen = frozen,
            fluids = fluidFreeze,
            world = selfManagedWorld,
            scrubs = scrubs,
            inspectors = inspecting.state,
            restorer = restorer,
            structure = structureRestorer,
            rollbacks = rollbacks,
        )
        Extensions.live.reservedFlags = builtInFlags()
        back.start()
        front.start()
        platform.ticks.every { actorCapture.follow(server.playerList.players) }
        val _ = DiskGuard.start(platform, scope)
        val _ = StorageGuard.start(
            platform = platform,
            scope = scope,
            store = store,
            entities = entityCapture,
        )
        val _ = scope.launch {
            while (isActive) {
                writeRate.sample()
                Telemetry.backlog(store.capture.backlog)
                delay(WRITE_RATE_SAMPLE_MILLIS.milliseconds)
            }
        }
    }

    /**
     * Stops writing history, and waits [timeoutMillis] at most for what is under way.
     *
     * Says whether everything made it.
     */
    fun close(timeoutMillis: Long): Boolean {
        blocks.flush()
        BlockWatch.live = null
        EntityWatch.live = null
        ActorWatch.live = null
        ItemWatch.live = null
        RollbackWatch.live = null
        WorldWatch.live = null
        PlayerWatch.live = null
        InspectWatch.live = null
        return store.closeAfter(timeoutMillis) {
            front.stop()
            back.stop()
            captures.stop()
            writing.cancel()
        }
    }

    private fun loggingAt(world: WorldId) = settings.logging.at(gameServer.worldName(world.uuid))

    private fun newScope() = CoroutineScope(SupervisorJob() + schedulers.async + platform.backgroundFailures())

    private fun readsFor(open: () -> Boolean) = TracelReads(
        itemForms = itemForms,
        actors = actors,
        captures = captures,
        rows = rows,
        open = open,
    )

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
        forwardCompatible = opening.forwardCompatible,
        locks = settings.store.locks,
        signer = signer,
        alive = alive,
    )

    private fun writesFor(running: () -> Boolean) = TracelWrites(
        server = live,
        scope = scope,
        rolledRecords = rolledRecords,
        foreignSteps = foreignSteps,
        pending = pending,
        blocks = writes::edits,
        material = material,
        pockets = { id -> server.playerList.getPlayer(id)?.let(items::pockets) },
        foreignRestorer = foreignRestorer,
        capabilities = capabilities,
        extensions = Extensions.live,
        running = running,
    )
}
