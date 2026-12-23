package com.tracel.platform.paper.services.startup

import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.WearCapture
import com.tracel.engine.capture.material.releaseFlows
import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.rollback.SignaledRollbacks
import com.tracel.engine.rollback.apply.RollbackExecutor
import com.tracel.engine.rollback.composer.RollbackComposer
import com.tracel.engine.rollback.foreign.ForeignRestoration
import com.tracel.engine.rollback.involution.InvolutionExecutor
import com.tracel.engine.rollback.involution.InvolutionJobCoordinator
import com.tracel.engine.rollback.job.RollbackJobCoordinator
import com.tracel.engine.rollback.journal.JournalExecutor
import com.tracel.engine.rollback.structure.StructureRestoration
import com.tracel.engine.rollback.structure.fluid.FluidFreeze
import com.tracel.model.holder.HolderId
import com.tracel.platform.common.Versions
import com.tracel.platform.common.lifecycle.Background
import com.tracel.platform.common.lifecycle.Lifecycle
import com.tracel.platform.common.storage.UnitOfWork
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.api.CommandApi
import com.tracel.platform.paper.api.TracelBackend
import com.tracel.platform.paper.api.access.Capabilities
import com.tracel.platform.paper.api.addon.Extensions
import com.tracel.platform.paper.api.addon.ItemNames
import com.tracel.platform.paper.api.admin.TracelAdmin
import com.tracel.platform.paper.api.read.HistoryRows
import com.tracel.platform.paper.api.rollback.Borrows
import com.tracel.platform.paper.api.rollback.TracelRollbacks
import com.tracel.platform.paper.api.write.TracelAttribution
import com.tracel.platform.paper.api.write.TracelQuiet
import com.tracel.platform.paper.bukkit.item.Experience
import com.tracel.platform.paper.bukkit.rollback.preview.PreviewWarmup
import com.tracel.platform.paper.bukkit.shadow.GenesisAudit
import com.tracel.platform.paper.bukkit.shadow.UnseenChanges
import com.tracel.platform.paper.capture.CaptureQueues
import com.tracel.platform.paper.capture.CommandCapture
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.Ignored
import com.tracel.platform.paper.capture.MaterialCapture
import com.tracel.platform.paper.capture.PendingCaptures
import com.tracel.platform.paper.capture.ShapeCapture
import com.tracel.platform.paper.cartridges.fluid.warmFluidShapes
import com.tracel.platform.paper.command.action.CoreProtectImportAction
import com.tracel.platform.paper.command.action.LookupAction
import com.tracel.platform.paper.command.action.support.PurgeGate
import com.tracel.platform.paper.command.action.support.RollbackLimits
import com.tracel.platform.paper.command.args.lookup.builtInFlags
import com.tracel.platform.paper.command.permission.CommandGuard
import com.tracel.platform.paper.command.scrub.Scrubs
import com.tracel.platform.paper.command.suggest.order.CommandOrderListener
import com.tracel.platform.paper.command.tree.ActionSet
import com.tracel.platform.paper.config.FileVersions
import com.tracel.platform.paper.config.ScopeLimits
import com.tracel.platform.paper.config.Settings
import com.tracel.platform.paper.config.TomlMigrator
import com.tracel.platform.paper.config.readSettings
import com.tracel.platform.paper.integration.luckperms.LuckPermsSupport
import com.tracel.platform.paper.integration.worldedit.WorldEditSupport
import com.tracel.platform.paper.listener.Listeners
import com.tracel.platform.paper.listener.registerObserved
import com.tracel.platform.paper.listener.session.specifics.InspectorState
import com.tracel.platform.paper.listener.session.specifics.PlayerModes
import com.tracel.platform.paper.listener.session.specifics.PlayerSessions
import com.tracel.platform.paper.listener.support.drop.BlockDrop
import com.tracel.platform.paper.listener.support.drop.BlockReleaseQueue
import com.tracel.platform.paper.listener.support.drop.HullDrop
import com.tracel.platform.paper.listener.support.drop.TrackedDrops
import com.tracel.platform.paper.listener.support.entity.LiveProjectile
import com.tracel.platform.paper.listener.support.flow.ignoranceIsPermanent
import com.tracel.platform.paper.listener.support.guard.FreezeGuard
import com.tracel.platform.paper.listener.support.guard.SelfManagedWorldGuard
import com.tracel.platform.paper.listener.support.guard.SpawnGuard
import com.tracel.platform.paper.listener.support.lectern.LecternPages
import com.tracel.platform.paper.listener.support.redstone.RedstoneTrigger
import com.tracel.platform.paper.listener.world.EntityKinds
import com.tracel.platform.paper.rollback.ForeignRestorer
import com.tracel.platform.paper.rollback.MaterialRestorer
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.rollback.TracelRollback
import com.tracel.platform.paper.services.maintenance.*
import com.tracel.platform.paper.services.monitoring.DiskGuard
import com.tracel.platform.paper.services.monitoring.StorageGuard
import com.tracel.platform.paper.services.monitoring.Telemetry
import com.tracel.platform.paper.services.monitoring.TickGovernor
import com.tracel.platform.paper.services.monitoring.TracelMetrics
import com.tracel.platform.paper.services.monitoring.WriteRate
import com.tracel.platform.paper.services.specifics.ActorWrites
import com.tracel.platform.paper.services.specifics.TracelSchedulers
import com.tracel.platform.paper.util.concurrent.GameClock
import com.tracel.platform.paper.util.text.Messages
import com.tracel.platform.paper.util.whereabouts.EntityWhereabouts
import com.tracel.platform.paper.util.whereabouts.GroundWhereabouts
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
import com.tracel.storage.history.*
import com.tracel.storage.ledger.StoredItemForms
import com.tracel.storage.ledger.StoredLotRepository
import com.tracel.storage.ledger.StoredPendingDeliveryRepository
import com.tracel.storage.ledger.StoredPendingWear
import com.tracel.storage.rollback.StoredForeignSteps
import com.tracel.storage.rollback.StoredJournal
import com.tracel.storage.rollback.StoredLeases
import com.tracel.storage.rollback.StoredRollbackJobRepository
import com.tracel.storage.world.StoredBlockNotes
import com.tracel.storage.world.StoredGroundPositions
import com.tracel.storage.world.StoredLiveEntities
import kotlinx.coroutines.*
import org.bukkit.Bukkit
import org.tomlj.Toml
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.milliseconds

private const val SIGNER = "Tracel"
private const val WHEREABOUTS_KEPT = 200_000
private const val WRITE_RATE_SAMPLE_MILLIS = 5_000L

/**
 * Wired plugin after a successful plugin enable.
 *
 * [front] is what players and plugins see, and stops first, on the server's own thread. [back] writes history:
 * already running, and stopped off that thread, in the time [store] gives it.
 */
internal class TracelRuntime(
    val store: StoredStoreAdmin,
    val actions: ActionSet,
    val commandCapture: CommandCapture,
    val front: Lifecycle,
    val back: Lifecycle,
)

/**
 * Run startup sequence.
 */
internal fun enableTracel(plugin: TracelPlugin): TracelRuntime {
    GameClock.start(plugin)
    // A development build runs only in developer mode
    Developer.require(plugin.pluginMeta.version)

    // Check supported Minecraft versions
    val forwardCompatible = MinecraftVersion.check(plugin.server.minecraftVersion, plugin)

    // Config
    plugin.dataFolder.mkdirs()

    // No room to write history: the server does not start. Nothing is opened before this
    DiskGuard.requireRoom(plugin.dataFolder.resolve("database"))
    val setup = SetupState(plugin.dataFolder.toPath())
    val settings = loadSettings(plugin, setup)
    val logging = settings.logging

    // Storage
    val storage = TracelStorage.open(plugin.dataFolder.resolve("database").toPath(), settings.store)
    resumeImport(plugin, storage)
    migrateStore(plugin, storage)
    val chrono = Chrono.of(storage)
    val entityKinds = EntityKinds()
    storage.interning.entityKinds = entityKinds
    val unit: UnitOfWork = storage
    val counters = StoredCounters(storage)
    val repo = StoredLotRepository(storage, counters)
    val ledger = LotLedger(repo)
    val log = StoredTransactionLog(storage)
    val worldLog = StoredWorldLog(storage, chrono)
    val wear = StoredWearLog(storage, counters)
    val actors = StoredActorFacts(storage)
    val events = StoredEventLog(storage)
    val store = StoredStoreAdmin(storage, chrono)
    val leases = StoredLeases(storage)
    val jobs = StoredRollbackJobRepository(storage, settings.undoDepth)
    val rolledBack = StoredRolledBack(storage)
    val foreign = StoredForeignHistory(storage, worldLog, log, events, counters)
    val foreignSteps = StoredForeignSteps(storage)
    val itemForms = StoredItemForms(storage)
    val containerSlots = StoredContainerSlotLog(storage, counters)
    val pendingDeliveries = StoredPendingDeliveryRepository(storage, counters)
    val pendingWear = StoredPendingWear(storage, counters)

    // Threads
    val schedulers = TracelSchedulers(plugin, storage.dispatcher)
    val scope = CoroutineScope(SupervisorJob() + schedulers.async + plugin.captureFailures())
    val governor = TickGovernor(plugin, settings.governor)
    Bukkit.getAsyncScheduler().runNow(plugin) { warmFluidShapes() }

    // What listeners and rollbacks keep between events
    val redstoneTriggers = RedstoneTrigger()
    val whereabouts = EntityWhereabouts(capacity = WHEREABOUTS_KEPT)
    val groundWhereabouts = GroundWhereabouts(StoredGroundPositions(storage))
    val selfManagedSpawns = SpawnGuard()
    val selfManagedWorld = SelfManagedWorldGuard()
    val frozen = FreezeGuard()
    val blockDrops = BlockDrop()
    val hullDrops = HullDrop()
    val inspectors = InspectorState()
    val fluidFreeze = FluidFreeze()
    LecternPages.open(StoredBlockNotes(storage))
    LiveProjectile.open(StoredLiveEntities(storage))

    // Capture
    val ignored = Ignored(logging)
    val pending = PendingCaptures(plugin, scope, unit)
    val gate = CaptureGate(storage.ring)
    val differ = SnapshotDiffer { holder ->
        ledger.totalsAt(holder).filterKeys { !Experience.isExperience(it) }.mapValues { it.value.raw }
    }
    val recorder = Recorder(ledger, log, counters::nextTxnId, ignored, counters::nextSeq)
    val wearCapture = WearCapture(repo, log, wear, counters::nextTxnId, counters::nextSeq)
    val worldCapture = WorldRecorder(worldLog, counters::nextSeq, counters::nextSeqRange)
    val entityCapture = EntityCaptureQueue(worldCapture, unit, waits = { store.writesStopped != null })
    val unseen = if (!logging.anywhere { it.blocks && it.unseen }) null else UnseenChanges.of(plugin.logger) { handles ->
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
    val genesis = if (!logging.anywhere { it.blocks && it.predates }) null else GenesisAudit.of(plugin) { handles, genesis, audited ->
        GenesisAudit(
            plugin = plugin,
            scope = scope,
            unit = unit,
            governor = governor,
            logging = logging,
            store = store,
            worldLog = worldLog,
            ignored = ignored,
            worldCapture = worldCapture,
            handles = handles,
            genesis = genesis,
            audited = audited,
        )
    }
    val drops = TrackedDrops(
        plugin = plugin,
        schedulers = schedulers,
        unit = unit,
        ledger = ledger,
        groundWhereabouts = groundWhereabouts,
        selfManagedSpawns = selfManagedSpawns,
        differ = differ,
        recorder = recorder,
        pending = pending,
    )
    val blockReleases = BlockReleaseQueue(
        unit = unit,
        ledger = ledger,
        blockDrops = blockDrops,
        differ = differ,
        recorder = recorder,
    )
    val shape = ShapeCapture(
        logging = logging,
        worldLog = worldLog,
        selfManagedWorld = selfManagedWorld,
        ignored = ignored,
        unseen = unseen,
        worldCapture = worldCapture,
        entityCapture = entityCapture,
        pending = pending,
        gate = gate,
    )
    val material = MaterialCapture(
        scope = scope,
        unit = unit,
        repo = repo,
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
        drops = drops,
    )
    val drainer = captureDrainer(storage, ledger, recorder, worldCapture, worldLog, counters)
    val captures = CaptureQueues(
        scope = scope,
        pending = pending,
        entities = entityCapture,
        releases = blockReleases,
        itemForms = itemForms,
        ground = groundWhereabouts,
        drain = drainer::drainThrough,
        startDrain = drainer::start,
        watch = plugin::haltIfCaptureDies,
    )

    // Rollbacks
    val journal = StoredJournal.forInvolution(storage)
    val rollback = RollbackJobCoordinator(
        repo,
        leases,
        JournalExecutor(
            RollbackExecutor(ledger, log, counters::nextSeq),
            StoredJournal.forRollback(storage),
            leases,
            counters::nextTxnId,
        ),
        jobs,
        ledgerVersion = repo::version,
        changedSince = repo::changedSince,
    )
    val undo = InvolutionJobCoordinator(
        jobs,
        repo,
        leases,
        InvolutionExecutor(ledger, log, counters::nextSeq),
        journal,
        counters::nextTxnId,
    )
    val restorer = MaterialRestorer(
        plugin = plugin,
        schedulers = schedulers,
        scope = scope,
        unit = unit,
        governor = governor,
        ledger = ledger,
        wear = wear,
        containerSlots = containerSlots,
        itemForms = itemForms,
        jobs = jobs,
        pendingDeliveries = pendingDeliveries,
        pendingWear = pendingWear,
        whereabouts = whereabouts,
        groundWhereabouts = groundWhereabouts,
        selfManagedSpawns = selfManagedSpawns,
        selfManagedWorld = selfManagedWorld,
        frozen = frozen,
        differ = differ,
        recorder = recorder,
        drops = drops,
    )
    val restoration = restorer.restoration
    val structureRestorer = StructureRestorer(
        plugin = plugin,
        schedulers = schedulers,
        scope = scope,
        governor = governor,
        whereabouts = whereabouts,
        selfManagedSpawns = selfManagedSpawns,
        selfManagedWorld = selfManagedWorld,
        fluidFreeze = fluidFreeze,
    )
    val itemNames = ItemNames(unit, log, itemForms)
    val foreignRestorer = ForeignRestorer(
        scope = scope,
        unit = unit,
        events = events,
        rolledBack = rolledBack,
        foreignSteps = foreignSteps,
        itemNames = itemNames,
        extensions = Extensions.live,
    )
    val host = TracelRollback(
        scope = scope,
        unit = unit,
        counters = counters,
        repo = repo,
        ledger = ledger,
        log = log,
        worldLog = worldLog,
        jobs = jobs,
        rolledBack = rolledBack,
        foreign = foreign,
        whereabouts = whereabouts,
        frozen = frozen,
        captures = captures,
        rollback = rollback,
        undo = undo,
        journal = journal,
    )
    val rollbacks = SignaledRollbacks(
        ForeignRestoration(
            foreignRestorer,
            RollbackComposer(host, StructureRestoration(structureRestorer), restoration, restoration),
        ),
        Extensions.live,
    )
    val warmup = PreviewWarmup(
        plugin = plugin,
        schedulers = schedulers,
        governor = governor,
        restoration = restoration,
    )
    val limits = RollbackLimits(settings.entityRestoreLimit, settings.blockConfirmLimit)

    // Upkeep
    val purging = AtomicBoolean(false)
    val purgeGate = PurgeGate { rollbacks.isRunning }
    val autoPurge = AutoPurge(
        store = store,
        gate = purgeGate,
        purging = purging,
        scope = scope,
        logger = plugin.logger,
        settings = settings.autoPurge,
        flushCapture = captures::flush,
    )
    val writeRate = WriteRate(total = { counters.seqIssued })
    val worldEdit = WorldEditSupport(
        plugin = plugin,
        logging = logging,
        pending = pending,
        shape = shape,
        material = material,
    )

    // API
    val exportDirectory = plugin.dataFolder.resolve("database").resolve("exports").toPath()
    val borrows = Borrows()
    fun rollbacksFor(
        signer: String,
        alive: () -> Boolean,
        by: HolderId? = HolderId.Plugin(signer),
        confirmed: Boolean = false,
        anywhere: Boolean = false,
    ) = TracelRollbacks(
        unit = unit,
        jobs = jobs,
        rolledBack = rolledBack,
        genesis = genesis,
        rollbacks = rollbacks,
        warmup = warmup,
        purgeGate = purgeGate,
        limits = limits,
        signer = signer,
        alive = alive,
        borrows = borrows,
        by = by,
        confirmed = confirmed,
        anywhere = anywhere,
    )

    fun adminFor(signer: String, alive: () -> Boolean) = TracelAdmin(
        plugin = plugin,
        store = store,
        foreign = foreign,
        differ = differ,
        pending = pending,
        captures = captures,
        rollbacks = rollbacks,
        purgeGate = purgeGate,
        purging = purging,
        autoPurge = autoPurge,
        writeRate = writeRate,
        exportDirectory = exportDirectory,
        forwardCompatible = forwardCompatible,
        signer = signer,
        alive = alive,
    )

    val capabilities = Capabilities(
        rollbacks = { signer, alive -> rollbacksFor(signer, alive) },
        attribution = { signer, alive ->
            TracelAttribution(
                schedulers = schedulers,
                counters = counters,
                events = events,
                selfManagedWorld = selfManagedWorld,
                pending = pending,
                shape = shape,
                material = material,
                signer = signer,
                alive = alive,
            )
        },
        admin = ::adminFor,
        quiet = { alive -> TracelQuiet(selfManagedWorld, unseen, alive) },
    )
    val rows = HistoryRows(
        log = log,
        worldLog = worldLog,
        events = events,
        rolledBack = rolledBack,
        itemNames = itemNames,
    )
    val access = settings.api
    val backend = TracelBackend(
        scope = scope,
        itemForms = itemForms,
        actors = actors,
        rolledBack = rolledBack,
        foreignSteps = foreignSteps,
        pending = pending,
        shape = shape,
        material = material,
        captures = captures,
        rows = rows,
        access = access,
        foreignRestorer = foreignRestorer,
        capabilities = capabilities,
        plugin = plugin,
    )
    val api = CommandApi(
        itemForms = itemForms,
        actors = actors,
        captures = captures,
        rows = rows,
        admin = adminFor(SIGNER) { true },
        rollbacksBy = { player, confirmed -> rollbacksFor(SIGNER, { true }, player, confirmed, anywhere = true) },
    )

    // Commands
    val paste = settings.paste
    val scrubs = Scrubs(plugin)
    val lookup = LookupAction(
        scope = scope,
        unseen = unseen,
        genesis = genesis,
        rows = rows,
        paste = paste,
        api = api,
    )
    val coreProtect = CoreProtectImportAction(scope, api)
    val actions = ActionSet(
        plugin = plugin,
        scope = scope,
        store = store,
        inspectors = inspectors,
        genesis = genesis,
        captures = captures,
        exportDirectory = exportDirectory,
        limits = limits,
        scrubs = scrubs,
        api = api,
        lookup = lookup,
        coreProtect = coreProtect,
    )
    val commandCapture = CommandCapture(
        logging = logging,
        selfManagedWorld = selfManagedWorld,
        pending = pending,
        shape = shape,
        material = material,
    )

    // From here on it runs. The queues come before the listeners that fill them
    val back = Lifecycle(
        plugin.logger,
        Background(scope),
        captures,
        RollbackCare(
            plugin = plugin,
            scope = scope,
            schedulers = schedulers,
            leases = leases,
            rollbacks = rollbacks,
        ),
        autoPurge,
        worldEdit,
        LuckPermsSupport(plugin),
    )
    back.start()

    val capture = EventCapture(
        shape = shape,
        material = material,
        pending = pending,
        selfManagedWorld = selfManagedWorld,
    )
    val chronicle = ChronoLog(storage, chrono)
    val listeners = Listeners(
        plugin = plugin,
        scope = scope,
        unit = unit,
        logging = logging,
        counters = counters,
        repo = repo,
        events = events,
        chronicle = chronicle,
        redstoneTriggers = redstoneTriggers,
        whereabouts = whereabouts,
        groundWhereabouts = groundWhereabouts,
        selfManagedSpawns = selfManagedSpawns,
        frozen = frozen,
        blockDrops = blockDrops,
        hullDrops = hullDrops,
        inspectors = inspectors,
        ignored = ignored,
        unseen = unseen,
        genesis = genesis,
        differ = differ,
        recorder = recorder,
        pending = pending,
        blockReleases = blockReleases,
        fluidFreeze = fluidFreeze,
        structureRestorer = structureRestorer,
        rollbacks = rollbacks,
        scrubs = scrubs,
        lookup = lookup,
        restorer = restorer,
        capture = capture,
    )
    listeners.register()
    registerObserved(CommandOrderListener(), plugin)
    registerObserved(CommandGuard(), plugin)
    registerObserved(entityKinds, plugin)
    val actorWrites = ActorWrites(scope)
    val modes = PlayerModes(actorWrites, actors)
    registerObserved(modes, plugin)
    modes.noteOnline()
    registerObserved(PlayerSessions(actorWrites, actors), plugin)
    Extensions.live.reservedFlags = builtInFlags()

    DiskGuard.start(plugin, scope, plugin.dataFolder.resolve("database"))
    StorageGuard.start(plugin, scope, store, entityCapture)
    scope.launch {
        while (isActive) {
            writeRate.sample()
            Telemetry.backlog(store.capture.backlog)
            delay(WRITE_RATE_SAMPLE_MILLIS.milliseconds)
        }
    }

    if (isDevelopmentBuild(plugin.pluginMeta.version)) {
        registerObserved(DevBuildListener(plugin.pluginMeta.version, plugin), plugin)
    }

    if (settings.updates.check) {
        val updates = UpdateChecker(plugin, scope)
        updates.start()
        registerObserved(UpdateListener(updates, plugin), plugin)
    }

    if (setup.pending) {
        val wizard = SetupListener(
            plugin = plugin,
            logging = logging,
            autoPurge = autoPurge,
            limits = limits,
            coreProtect = coreProtect,
            state = setup,
        )
        registerObserved(wizard, plugin)
    }

    val metrics = TracelMetrics(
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

    plugin.logger.info("Tracel ${plugin.pluginMeta.version} enabled.")

    return TracelRuntime(
        store = store,
        actions = actions,
        commandCapture = commandCapture,
        front = Lifecycle(plugin.logger, scrubs, metrics, backend),
        back = back,
    )
}

/**
 * Reads `config.toml`, written or brought up to date first if it has to be; the first time, [setup] begins.
 */
private fun loadSettings(plugin: TracelPlugin, setup: SetupState): Settings {
    val configFile = plugin.dataFolder.resolve("config.toml")
    val firstRun = !configFile.exists()
    if (firstRun) plugin.saveResource("config.toml", false)
    TomlMigrator.migrateFile(
        configFile.toPath(), Versions.Format.CONFIG, FileVersions.CONFIG_STEPS, plugin.logger, announce = !firstRun,
    )
    if (firstRun) setup.begin()
    val config = Toml.parse(configFile.toPath())
    config.errors().forEach { plugin.logger.severe(it.toString()) }
    Messages.load(plugin)

    val settings = readSettings(
        config.getTable("advanced"),
        config.getTable("rollback"),
        complain = { plugin.logger.severe(it) },
        paste = config.getTable("paste"),
        purge = config.getTable("purge"),
        logging = config.getTable("logging"),
        updates = config.getTable("updates"),
        api = config.getTable("api"),
        lookup = config.getTable("lookup"),
    )
    ScopeLimits.rollbackMaxBlocks = settings.rollbackMaxRadius
    ScopeLimits.nearRadius = settings.nearRadius
    return settings
}

/**
 * Takes what the capture ring holds to the ledger and the logs.
 */
private fun captureDrainer(
    storage: TracelStorage,
    ledger: LotLedger,
    recorder: Recorder,
    worldCapture: WorldRecorder,
    worldLog: StoredWorldLog,
    counters: StoredCounters,
) = CaptureDrainer(
    storage = storage,
    ring = storage.ring,
    interning = storage.interning,
    sink = { deltas, epochMillis, cause, causedBy ->
        recorder.record(deltas, epochMillis, cause, causedBy, mintShortfall = ::ignoranceIsPermanent)
    },
    releaseSink = { from, to, epochMillis, cause, causedBy ->
        val flows = ledger.releaseFlows(from, to)
        if (flows.isNotEmpty()) recorder.recordDirect(flows, epochMillis, cause, causedBy)
    },
    worldSink = { edits -> worldCapture.record(edits) },
    rawWorldSink = { raw -> worldLog.appendRaw(raw, counters::nextSeqRange) },
    placedSink = { placed ->
        recorder.record(
            placed.deltas,
            placed.epochMillis,
            placed.cause,
            placed.causedBy,
            placed.at,
            ::ignoranceIsPermanent,
        )
    },
)

/**
 * Migrate the store to the latest format.
 */
internal fun migrateStore(plugin: TracelPlugin, storage: TracelStorage) {
    val outcome = StoreFormat.ensure(storage)
    if (outcome.migrated) plugin.logger.info("Migrated the database from format ${outcome.from} to ${outcome.to}.")
}

/**
 * Resume an interrupted import.
 */
internal fun resumeImport(plugin: TracelPlugin, storage: TracelStorage) {
    val pending = InterruptedImport.pending(storage) ?: return
    plugin.logger.info("Finishing the import of ${pending.file}, which was cut short.")
    InterruptedImport.resume(storage)
    plugin.logger.info("Import finished.")
}
