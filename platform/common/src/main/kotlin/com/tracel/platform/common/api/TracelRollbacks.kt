package com.tracel.platform.common.api

import com.tracel.engine.common.io.Trouble
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.RecordKind
import com.tracel.api.history.RecordFilter
import com.tracel.api.item.ItemHolder
import com.tracel.api.result.Result
import com.tracel.api.result.errorOrNull
import com.tracel.api.result.getOrElse
import com.tracel.api.result.map
import com.tracel.api.rollback.*
import com.tracel.api.rollback.BeyondHistory
import com.tracel.api.rollback.RollbackJobId
import com.tracel.api.rollback.RollbackPlan
import com.tracel.api.world.LookupArea
import com.tracel.api.world.NamespacedName
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.report
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescue
import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.*
import com.tracel.engine.model.world.TILE_SHIFT
import com.tracel.engine.rollback.RollbackFeature
import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.job.RolledRecords
import com.tracel.platform.common.api.history.MaterialAliases
import com.tracel.platform.common.capture.isAirLike
import com.tracel.platform.common.command.flag.ScopeLimits
import com.tracel.platform.common.command.rollback.RollbackLimits
import com.tracel.platform.common.maintenance.PurgeGate
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.rollback.preview.PreviewWarmup
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.logging.Logger
import kotlin.Result as Caught
import com.tracel.engine.model.cause.CauseKind as ModelCause
import com.tracel.engine.model.rollback.RollbackJobId as ModelJob
import com.tracel.engine.model.rollback.RollbackPlan as MaterialPlan

private val logger = Logger.getLogger("com.tracel.TracelRollbacks")

private const val ATTEMPTS = 3
private const val NOW_SLACK_MILLIS = 1_000L

/**
 * [Rollbacks] for one plugin, or for the commands: `/tracel rollback` and its undo run
 * through these too, signed as the player who typed them.
 *
 * Every job it runs is signed with [by], so lookups and undo know whose it was.
 */
public class TracelRollbacks(
    private val unit: UnitOfWork,
    private val jobs: RollbackJobs,
    private val rolledRecords: RolledRecords,
    private val rollbacks: RollbackFeature,
    private val warmup: PreviewWarmup,
    private val purgeGate: PurgeGate,
    private val limits: RollbackLimits,
    private val recovered: Deferred<List<Recovered>>,
    private val by: HolderId?,
    private val alive: () -> Boolean,
    private val materials: MaterialResolver = MaterialAliases::resolve,
) : Rollbacks {
    private class Ended(val area: BorrowedArea, val error: RollbackError) :
        RuntimeException(error.toString(), null, false, false)

    private inner class Borrowed(override val area: LookupArea) : BorrowedArea {
        private val turn = Mutex()

        @Volatile
        private var over = false

        /**
         * Runs [block]. What it throws is its own, and is handed on once nothing is held any more.
         */
        suspend fun <T> lend(block: suspend BorrowedArea.() -> T): Result<Caught<T>, RollbackError> {
            val got = runCatching { block() }
            over = true
            val ended = got.exceptionOrNull() as? Ended
            return if (ended?.area === this) Result.Error(ended.error) else Result.Ok(got)
        }

        override suspend fun rollback(since: Instant, what: RecordFilter, build: RollbackSpec.() -> Unit): RollbackApplied {
            check(!over) { "This borrow { } block has already ended; its area does not outlive it." }
            val spec = RollbackSpec(what).apply(build)
            val query = HistoryQuery(
                area = area,
                since = since,
                until = spec.until,
                what = spec.what,
            )
            return turn.withLock { run(query, spec) }.getOrElse { throw Ended(this, it) }
        }

        private suspend fun run(query: HistoryQuery, spec: RollbackSpec): Result<RollbackApplied, RollbackError> {
            val filter = ApiConversions.filter(query, materials)
                .getOrElse { return Result.Error(RollbackError.Unsupported(it.toString())) }
            val upToNow = spec.until?.isBefore(Instant.now().minusMillis(NOW_SLACK_MILLIS)) != true
            repeat(ATTEMPTS) {
                refusal()?.let { return Result.Error(it) }
                val plan = safely { Result.Ok(Plan(plan(query.what, filter, spec.how.beyondHistory && upToNow))) }.getOrElse { return Result.Error(it) }
                if (spec.look?.invoke(plan) == false) return Result.Error(RollbackError.Declined(plan))
                plan.refusal(spec.how)?.let { return Result.Error(it) }
                val got = safely { plan.apply(spec.how) }
                if (got.errorOrNull() !is RollbackError.Stale) return got
            }
            return Result.Error(RollbackError.Stale(ATTEMPTS))
        }

        private suspend fun plan(what: RecordFilter, filter: LookupFilter, beyondHistory: Boolean): Planned = rollbacks.plan(
            filter = filter,
            structure = RecordKind.BLOCK in what.kinds || RecordKind.ENTITY in what.kinds,
            material = RecordKind.ITEM in what.kinds,
            beyondHistory = beyondHistory,
        )
    }

    private inner class Plan(private val planned: Planned) : RollbackPlan {
        private val composite = planned.composite
        private val material = composite.material

        override val blocks: Int get() = composite.structureCount
        override val restores: Int get() = composite.create.size
        override val removals: Int get() = composite.destroy.size
        override val entities: Int
            get() = composite.create.loose().count { it is StructureStep.SpawnEntity && it.expected == null }
        override val entityTypes: Map<NamespacedName, Int> get() = entityTypes(composite.create)
        override val blockChanges: List<PlannedBlock>
            get() = (composite.create.asSequence() + composite.destroy.asSequence())
                .filterIsInstance<StructureStep.SetBlock>()
                .map { (val at, val target, val expected) -> PlannedBlock(ApiConversions.place(at), target.data.value, expected.data.value) }
                .toList()
        override val balance: ItemBalance
            get() = balanceOf(material)
        override val complete: Boolean get() = planned.flushed
        override val imported: Int get() = planned.imported
        override val foreign: Int get() = planned.foreign.size
        override val beyondHistory: BeyondHistory?
            get() = planned.beyond?.let { (val beganAtMillis, val blocks, val kept) ->
                BeyondHistory(
                    began = Instant.ofEpochMilli(beganAtMillis),
                    blocks = blocks,
                    kept = kept,
                )
            }
        override val isEmpty: Boolean get() = composite.isEmpty && planned.foreign.isEmpty()

        override suspend fun warm() = warmup.warm(planned)

        fun refusal(how: RollbackSpec.How): RollbackError? = when {
            isEmpty -> RollbackError.NothingToDo
            !how.manyEntities && entities > limits.entities ->
                RollbackError.OverBudget("entities", limits.entities.toLong(), entities.toLong())
            !how.mint && material.mintCount > 0 -> RollbackError.WouldMint(material.mintCount)
            else -> null
        }

        suspend fun apply(how: RollbackSpec.How): Result<RollbackApplied, RollbackError> {
            val strict = how.conflicts == ConflictPolicy.SKIP
            return when (val outcome = rollbacks.apply(planned.copy(by = by), strict)) {
                is RollbackResult.Done -> {
                    val items = material.takeCount + material.unmakeCount + material.mintCount
                    if (outcome.structure.count == 0 && items == 0) {
                        unit.atomically { jobs.markUndone(outcome.job) }
                        rolledRecords.restore(outcome.job.raw)
                    }
                    Result.Ok(Applied(outcome))
                }
                RollbackResult.Stale -> Result.Error(RollbackError.Stale(1))
                is Unreachable -> Result.Error(unreachable(outcome))
                is WorldMissing -> Result.Error(RollbackError.WorldNotLoaded(outcome.world.uuid))
                is Blocked -> Result.Error(blocked(outcome))
            }
        }
    }

    private class Applied(done: RollbackResult.Done) : RollbackApplied {
        override val job: RollbackJobId = RollbackJobId(done.job.raw)
        override val changed: Int = done.structure.count
        override val removed: Int = done.structure.applied.let { applied ->
            applied.packed().sumOf { tile -> tile.countTargets { it.isAirLike } } + applied.loose().count {
                it is StructureStep.RemoveEntity || (it is StructureStep.SetBlock && it.target.isAirLike)
            }
        }
        override val restored: Int = changed - removed
        override val balance: ItemBalance = balanceOf(done.plan.composite.material)
        override val foreign: Int = done.plan.foreign.size
        override val records: Int = done.plan.taken.size
        override val skipped: Int = done.structure.skipped.size
        override val overwritten: Int = done.structure.overwritten
        override val itemsRestored: Boolean = done.material.fullyRestored
    }

    override suspend fun <T> borrow(area: LookupArea, block: suspend BorrowedArea.() -> T): Result<T, RollbackError> {
        (refusal() ?: tooWide(area))?.let { return Result.Error(it) }
        return gated {
            rollbacks.holdingStill(ApiConversions.region(area)) { Borrowed(area).lend(block) }
        }.map { it.getOrThrow() }
    }

    override suspend fun undo(job: RollbackJobId): Result<RollbackUndone, RollbackError> {
        refusal()?.let { return Result.Error(it) }
        return gated { undoGated(ModelJob(job.raw)) }
    }

    override suspend fun undoPreview(job: RollbackJobId): Result<UndoPreview, RollbackError> {
        refusal()?.let { return Result.Error(it) }
        if (!jobs.isUndoableBy(by, ModelJob(job.raw))) return Result.Error(RollbackError.NotUndoable)
        (val create, val destroy) = unit.atomically { jobs.find(ModelJob(job.raw)) }
            ?: return Result.Error(RollbackError.NotUndoable)
        return Result.Ok(UndoPreview(job, entityTypes((create + destroy).map { it.inverse() }), create.size + destroy.size))
    }

    override suspend fun latest(): RollbackJobId? =
        jobs.latestBy(by)?.let { RollbackJobId(it.raw) }

    override suspend fun recovered(): Result<List<RecoveredRollback>, RollbackError> {
        refusal()?.let { return Result.Error(it) }
        return rescue({ failure -> Result.Error(RollbackError.Failed(failure.messageOrName())) }) {
            Result.Ok(recovered.await().map(::shown))
        }
    }

    private fun shown(job: Recovered) = RecoveredRollback(
        job = RollbackJobId(job.id.raw),
        by = ActorHolders.actor(job.by, ModelCause.UNKNOWN),
        end = RecoveredRollback.End.valueOf(job.end.name),
        unsure = job.unsure.mapTo(HashSet(), ActorHolders::holder),
    )

    private fun refusal(): RollbackError? = if (alive()) null else RollbackError.Revoked

    private fun tooWide(area: LookupArea): RollbackError? {
        val max = ScopeLimits.rollbackMaxBlocks ?: return null
        val radius = when (area) {
            is LookupArea.Around -> area.radius
            is LookupArea.Cube -> maxOf(area.maxX - area.minX, area.maxZ - area.minZ) / 2
            is LookupArea.Chunks -> area.radius shl TILE_SHIFT
            is LookupArea.World, LookupArea.Server -> 0
        }
        return if (radius > max) RollbackError.OverBudget("radius", max.toLong(), radius.toLong()) else null
    }

    private suspend fun <T> gated(work: suspend () -> Result<T, RollbackError>): Result<T, RollbackError> {
        if (!rollbacks.slot.claim()) return Result.Error(RollbackError.Busy)
        return try {
            safely {
                purgeGate.awaitSlice()
                work()
            }
        } finally {
            rollbacks.slot.release()
        }
    }

    private suspend fun <T> safely(work: suspend () -> Result<T, RollbackError>): Result<T, RollbackError> =
        rescue({ failure ->
            Telemetry.error(failure)
            val tracker = RollbackTracker.here()
            logger.report(
                Trouble.CORE_FAILURE,
                "a rollback or an undo was aborted.",
                "Reason" to failure.messageOrName(),
                "Outcome" to "not known, check the place by hand",
                "Run by" to tracker?.by,
                failure = failure,
            )
            Result.Error(RollbackError.Failed(failure.messageOrName()))
        }) { work() }

    private suspend fun undoGated(job: ModelJob): Result<RollbackUndone, RollbackError> {
        if (!jobs.isUndoableBy(by, job)) return Result.Error(RollbackError.NotUndoable)
        return when (val outcome = rollbacks.undo(job)) {
            is UndoResult.Done -> Result.Ok(
                RollbackUndone(
                    RollbackJobId(job.raw),
                    outcome.structure.count,
                    outcome.structure.skipped.size,
                    outcome.material.fullyRestored,
                ),
            )
            UndoResult.NotFound, UndoResult.AlreadyUndone -> Result.Error(RollbackError.NotUndoable)
            is UndoResult.OutOfOrder -> Result.Error(RollbackError.OutOfOrder(outcome.newer.map { RollbackJobId(it.raw) }))
            is UndoResult.Failed -> Result.Error(RollbackError.Failed(outcome.reason))
            is Unreachable -> Result.Error(unreachable(outcome))
            is WorldMissing -> Result.Error(RollbackError.WorldNotLoaded(outcome.world.uuid))
            is Blocked -> Result.Error(blocked(outcome))
        }
    }

    private fun unreachable(outcome: Unreachable): RollbackError = when (val holder = outcome.holder) {
        is HolderId.Custom ->
            RollbackError.AddonMissing(ItemHolder.Custom(ApiConversions.kind(holder.kind), holder.id), outcome.reason)
        else -> RollbackError.Unreachable(ActorHolders.holder(holder), outcome.reason)
    }

    private suspend fun blocked(outcome: Blocked): RollbackError.Blocked {
        val holds = outcome.conflicts.values.groupingBy { it }.eachCount().map { [job, lots] ->
            val owner = unit.atomically { jobs.find(job) }?.by
            RollbackError.Blocked.Hold(RollbackJobId(job.raw), ActorHolders.actor(owner, ModelCause.UNKNOWN), lots)
        }
        return RollbackError.Blocked(holds.sortedBy { it.job })
    }
}

/**
 * How many of each kind [steps] bring back.
 */
internal fun entityTypes(steps: List<StructureStep>): Map<NamespacedName, Int> =
    steps.loose().filterIsInstance<StructureStep.SpawnEntity>().filter { it.expected == null }
        .groupingBy { ApiConversions.kind(it.shape.type.value) }.eachCount()

private fun balanceOf(plan: MaterialPlan): ItemBalance = ItemBalance(
    taken = plan.itemsTaken.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
    unmade = plan.unmakeCount,
    minted = plan.itemsMinted.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
)
