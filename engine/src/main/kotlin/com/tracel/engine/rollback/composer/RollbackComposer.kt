package com.tracel.engine.rollback.composer

import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.log.TransactionLog
import com.tracel.engine.log.WorldLog
import com.tracel.engine.log.foreign.ForeignHistory
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.rollback.RollbackResult
import com.tracel.engine.model.rollback.UndoResult
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.rollback.RollbackFeature
import com.tracel.engine.rollback.composer.apply.Layouts
import com.tracel.engine.rollback.composer.apply.RollbackApplier
import com.tracel.engine.rollback.composer.apply.RollbackApprover
import com.tracel.engine.rollback.composer.apply.RollbackRehearsal
import com.tracel.engine.rollback.composer.apply.RollbackRequest
import com.tracel.engine.rollback.composer.history.HistoryReader
import com.tracel.engine.rollback.composer.history.NewerJobs
import com.tracel.engine.rollback.composer.history.TouchedSince
import com.tracel.engine.rollback.composer.planning.BlockPlanning
import com.tracel.engine.rollback.composer.planning.ItemPlanning
import com.tracel.engine.rollback.composer.planning.RollbackPlanning
import com.tracel.engine.rollback.composer.recovery.Recovery
import com.tracel.engine.rollback.composer.recovery.RecoveryApplier
import com.tracel.engine.rollback.composer.recovery.RecoveryApprover
import com.tracel.engine.rollback.composer.recovery.RecoveryItems
import com.tracel.engine.rollback.composer.recovery.RecoveryPlanner
import com.tracel.engine.rollback.composer.undo.UndoApplier
import com.tracel.engine.rollback.composer.undo.UndoApprover
import com.tracel.engine.rollback.composer.undo.UndoPlanner
import com.tracel.engine.rollback.composer.writing.OrderGate
import com.tracel.engine.rollback.composer.writing.WorldWriting
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.job.RollbackProgress
import com.tracel.engine.rollback.job.RollbackSlot
import com.tracel.engine.rollback.job.RolledRecords
import com.tracel.engine.rollback.ledger.LedgerJournal
import com.tracel.engine.rollback.ledger.apply.RollbackLedger
import com.tracel.engine.rollback.ledger.undo.UndoLedger
import com.tracel.engine.rollback.material.Cargo
import com.tracel.engine.rollback.material.Materials
import com.tracel.engine.rollback.material.WorldCensus
import com.tracel.engine.rollback.structure.Structures
import com.tracel.engine.rollback.world.Rules
import com.tracel.engine.rollback.world.World
import com.tracel.engine.store.Counters
import kotlinx.coroutines.CoroutineScope
import kotlin.time.Duration

/**
 * Puts the parts of a rollback together, and hands every request to the one it is for.
 *
 * Items move only after the ledger and the blocks they go into: a container that shows up
 * after its contents is empty.
 */
public class RollbackComposer(
    scope: CoroutineScope,
    ledger: LotLedger,
    log: TransactionLog,
    worldLog: WorldLog,
    foreign: ForeignHistory,
    counters: Counters,
    jobs: RollbackJobs,
    rolledRecords: RolledRecords,
    journal: LedgerJournal,
    rollbackLedger: RollbackLedger,
    undoLedger: UndoLedger,
    private val structure: Structures,
    material: Materials,
    census: WorldCensus,
    live: World,
    rules: Rules,
) : RollbackFeature {
    override val slot: RollbackSlot = RollbackSlot()

    private val writing = WorldWriting(structure, rules, scope)
    private val gate = OrderGate(structure, material, live)
    private val cargo = Cargo(ledger, rules)
    private val layouts = Layouts(cargo, rules)
    private val progress = RollbackProgress(jobs, rolledRecords, journal)

    private val planning = RollbackPlanning(
        reader = HistoryReader(worldLog, log, foreign, rules),
        blocks = BlockPlanning(worldLog),
        items = ItemPlanning(ledger, log),
        census = census,
        live = live,
        rules = rules,
    )
    private val rehearsal = RollbackRehearsal(
        planning = planning,
        worldLog = worldLog,
        structure = structure,
        jobs = jobs,
        slot = slot,
    )
    private val approver = RollbackApprover(
        gate = gate,
        material = material,
        cargo = cargo,
        layouts = layouts,
        ledger = rollbackLedger,
        counters = counters,
    )
    private val applier = RollbackApplier(
        structure = structure,
        material = material,
        ledger = rollbackLedger,
        progress = progress,
        writing = writing,
        live = live,
        rules = rules,
    )
    private val undoApprover = UndoApprover(
        gate = gate,
        planner = UndoPlanner(ledger, material, cargo, rules),
        newer = NewerJobs(jobs),
        progress = progress,
    )
    private val undoApplier = UndoApplier(
        structure = structure,
        material = material,
        ledger = undoLedger,
        progress = progress,
        writing = writing,
    )
    override val recovery: Recovery = Recovery(
        approver = RecoveryApprover(
            structure = structure,
            ledger = rollbackLedger,
            progress = progress,
            planner = RecoveryPlanner(material, layouts, RecoveryItems(material, ledger), TouchedSince(worldLog)),
            gate = gate,
            undo = ::takeBack,
        ),
        applier = RecoveryApplier(
            structure = structure,
            material = material,
            progress = progress,
            writing = writing,
            rules = rules,
        ),
        progress = progress,
        slot = slot,
    )

    override suspend fun plan(filter: LookupFilter, structure: Boolean, material: Boolean): Planned =
        planning.plan(filter, structure, material)

    override suspend fun <T> holdingStill(region: LookupRegion?, work: suspend () -> T): T =
        structure.holdingArea(region, work)

    override suspend fun apply(planned: Planned, strict: Boolean): RollbackResult =
        slot.applying(planned.taken.size.toLong()) { approver.approve(RollbackRequest(planned, strict), applier) }

    override suspend fun undo(job: RollbackJobId): UndoResult = slot.running { takeBack(job) }

    private suspend fun takeBack(job: RollbackJobId): UndoResult = undoApprover.approve(job, undoApplier)

    override suspend fun rehearse(time: Duration): Boolean = rehearsal.run(time)
}
