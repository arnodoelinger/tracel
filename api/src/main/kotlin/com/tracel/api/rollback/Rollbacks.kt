package com.tracel.api.rollback

import com.tracel.api.history.RecordFilter
import com.tracel.api.history.ago
import com.tracel.api.internal.async
import com.tracel.api.result.Result
import com.tracel.api.world.LookupArea
import com.tracel.api.world.NamespacedName
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import kotlin.time.Duration
import java.time.Duration as JavaDuration

/**
 * Rolling back, for a plugin granted `rollback`. Borrow an area, then roll it back:
 * ```
 * rollbacks.borrow(arena) {
 *     rollback(last = 2.hours) {
 *         what { by(griefer) }
 *         how { conflicts = ConflictPolicy.OVERWRITE }
 *         preview { plan -> plan.blocks < 10_000 }
 *     }
 * }
 * ```
 *
 * Only the time is required, and all three blocks may be left out.
 *
 * @since 1.0.x
 */
public interface Rollbacks {
    /**
     * Runs [block] with [area] borrowed.
     *
     * Warning: until it ends no other rollback or undo runs, not even one a player types, and the
     * fluids of the area stand still. Keep it short, and never wait for a player here.
     *
     * A rollback inside that does not happen ends the block, and its error is the answer here;
     * what the block rolled back before that stays rolled back.
     *
     * Fails with:
     * - [RollbackError.Busy] when somebody else is rolling back or undoing;
     * - [RollbackError.OverBudget] when [area] is wider than `max-radius` in
     *   [`[rollback]`](https://github.com/arnodoelinger/tracel/wiki/%C2%A73.-Configuration#312-rollback)
     *   of the config; a whole world, or all of them, is not held to it;
     * - [RollbackError.Revoked] when the connection is closed;
     * - whatever error a rollback inside ended with.
     *
     * What [block] throws itself is thrown on.
     *
     * @param area where the rollbacks inside may reach.
     * @param block what to do while the area is borrowed.
     *
     * @return what [block] returned.
     */
    public suspend fun <T> borrow(area: LookupArea, block: suspend BorrowedArea.() -> T): Result<T, RollbackError>

    /**
     * Undoes rollback [job], one this plugin made earlier, even before a restart.
     *
     * Fails with:
     * - [RollbackError.Busy] when somebody else is rolling back or undoing;
     * - [RollbackError.NotUndoable] when it is not this plugin's to undo, or no longer can be;
     * - [RollbackError.OutOfOrder] when later rollbacks touched the same things;
     * - [RollbackError.Blocked], [RollbackError.Unreachable], [RollbackError.AddonMissing] or
     *   [RollbackError.WorldNotLoaded] when it cannot put everything back;
     * - [RollbackError.Revoked] when the connection is closed;
     * - [RollbackError.Failed] when it broke.
     *
     * @param job the rollback to undo, from [RollbackApplied.job] or [latest].
     *
     * @return what the undo did.
     */
    public suspend fun undo(job: RollbackJobId): Result<RollbackUndone, RollbackError>

    /**
     * What undoing [job] would bring back, for asking first.
     *
     * Changes nothing, and does not wait for other rollbacks.
     *
     * Fails with [RollbackError.NotUndoable] when it is not this plugin's to undo, or no longer can
     * be, and [RollbackError.Revoked] when the connection is closed.
     *
     * @param job the rollback to look at.
     *
     * @return what [undo] would do.
     */
    public suspend fun undoPreview(job: RollbackJobId): Result<UndoPreview, RollbackError>

    /**
     * The newest rollback of this plugin that is not undone yet, or `null`.
     */
    public suspend fun latest(): RollbackJobId?

    /**
     * The rollbacks and undos the last shutdown cut short, anybody's, and how each ended.
     * Usually none.
     *
     * They are finished right after a start; this waits until they are.
     *
     * @return each of them; empty when nothing was cut short.
     */
    public suspend fun recovered(): Result<List<RecoveredRollback>, RollbackError>

    /**
     * [borrow] and one rollback in it, for `Java`: takes back what happened in [area]
     * at [since] or later.
     *
     * @param area where to roll back.
     * @param since the earliest moment to take back, included.
     * @param build what to take back and how.
     *
     * @return completes with what the rollback did, or why it did not happen.
     */
    public fun rollbackAsync(
        area: LookupArea,
        since: Instant,
        build: Consumer<RollbackSpec>,
    ): CompletableFuture<Result<RollbackApplied, RollbackError>> =
        async { borrow(area) { rollback(since) { build.accept(this) } } }

    /**
     * [rollbackAsync] of the [last] while.
     *
     * @param area where to roll back.
     * @param last how far back to go.
     * @param build what to take back and how.
     *
     * @return completes with what the rollback did, or why it did not happen.
     *
     * @throws IllegalArgumentException when [last] is not positive.
     */
    public fun rollbackAsync(
        area: LookupArea,
        last: JavaDuration,
        build: Consumer<RollbackSpec>,
    ): CompletableFuture<Result<RollbackApplied, RollbackError>> = rollbackAsync(area, ago(last), build)

    /**
     * [undo], for `Java`.
     *
     * @param job the rollback to undo.
     *
     * @return completes with what [undo] returns.
     */
    public fun undoAsync(job: RollbackJobId): CompletableFuture<Result<RollbackUndone, RollbackError>> =
        async { undo(job) }

    /**
     * [undoPreview], for `Java`.
     *
     * @param job the rollback to look at.
     *
     * @return completes with what [undoPreview] returns.
     */
    public fun undoPreviewAsync(job: RollbackJobId): CompletableFuture<Result<UndoPreview, RollbackError>> =
        async { undoPreview(job) }

    /**
     * [latest], for `Java`.
     *
     * @return completes with what [latest] returns.
     */
    public fun latestAsync(): CompletableFuture<RollbackJobId?> = async { latest() }

    /**
     * [recovered], for `Java`.
     *
     * @return completes with what [recovered] returns.
     */
    public fun recoveredAsync(): CompletableFuture<Result<List<RecoveredRollback>, RollbackError>> =
        async { recovered() }
}

/**
 * An area borrowed for the length of a `borrow` block, and of no use after it.
 *
 * @since 1.0.x
 */
public interface BorrowedArea {
    /**
     * What is borrowed.
     */
    public val area: LookupArea

    /**
     * Takes back what happened in [area] at [since] or later: everything, or only [what] and what
     * [build] narrows it to.
     *
     * There is no error to check: a rollback that does not happen ends the whole `borrow` block.
     *
     * @param since the earliest moment to take back, included.
     * @param what which records to take back.
     * @param build narrows it further, and says how.
     *
     * @return what it did, with the [RollbackApplied.job] to undo it by.
     *
     * @throws IllegalStateException when the `borrow` block has already ended.
     */
    public suspend fun rollback(
        since: Instant,
        what: RecordFilter = RecordFilter(),
        build: RollbackSpec.() -> Unit = {},
    ): RollbackApplied

    /**
     * Takes back the [last] while.
     *
     * @param last how far back to go.
     * @param what which records to take back.
     * @param build narrows it further, and says how.
     *
     * @return what it did, with the [RollbackApplied.job] to undo it by.
     *
     * @throws IllegalArgumentException when [last] is not positive.
     * @throws IllegalStateException when the `borrow` block has already ended.
     */
    public suspend fun rollback(
        last: Duration,
        what: RecordFilter = RecordFilter(),
        build: RollbackSpec.() -> Unit = {},
    ): RollbackApplied = rollback(ago(last), what, build)
}

/**
 * What an undo would do: [blocks] is how many changes it would make.
 *
 * @property job the rollback it would undo.
 * @property entityTypes the entities it would bring back, counted by type.
 * @property blocks how many block and entity changes it would make.
 *
 * @since 1.0.x
 */
public data class UndoPreview(
    public val job: RollbackJobId,
    public val entityTypes: Map<NamespacedName, Int>,
    public val blocks: Int,
) {
    /**
     * How many entities it brings back.
     */
    public val entities: Int get() = entityTypes.values.sum()
}
