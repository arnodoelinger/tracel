package com.tracel.api.rollback

import com.tracel.api.Unstable
import com.tracel.api.history.What
import com.tracel.api.history.ago
import com.tracel.api.internal.async
import com.tracel.api.result.Res
import com.tracel.api.world.LookupArea
import com.tracel.api.world.NamespacedName
import com.tracel.api.world.area
import java.time.Duration as JavaDuration
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import org.bukkit.Server
import org.bukkit.World
import java.time.Instant
import kotlin.time.Duration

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
@Unstable
public interface Rollbacks {
    /**
     * Runs [block] with [area] borrowed: until it ends no other rollback or undo runs, not even one a
     * player types, and the fluids of the area stand still. Keep it short.
     *
     * A rollback inside that does not happen ends the block, and its error is the answer here;
     * what the block rolled back before that stays rolled back.
     *
     * [RollbackError.Busy] when somebody else is rolling back or undoing.
     */
    public suspend fun <T> borrow(area: LookupArea, block: suspend BorrowedArea.() -> T): Res<T, RollbackError>

    /**
     * [borrow] of a whole world.
     */
    public suspend fun <T> borrow(world: World, block: suspend BorrowedArea.() -> T): Res<T, RollbackError> =
        borrow(world.area, block)

    /**
     * [borrow] of every world.
     */
    public suspend fun <T> borrow(server: Server, block: suspend BorrowedArea.() -> T): Res<T, RollbackError> =
        borrow(server.area, block)

    /**
     * Undoes rollback [job], one this plugin made earlier, even before a restart.
     */
    public suspend fun undo(job: RollbackJobId): Res<RollbackUndone, RollbackError>

    /**
     * What undoing [job] would bring back, for asking first.
     */
    public suspend fun undoPreview(job: RollbackJobId): Res<UndoPreview, RollbackError>

    /**
     * The newest rollback of this plugin that is not undone yet, or `null`.
     */
    public suspend fun latest(): RollbackJobId?

    /**
     * The rollbacks and undos the last shutdown cut short, anybody's, and how each ended.
     * Usually none.
     *
     * They are finished right after a start; this waits until they are.
     */
    public suspend fun recovered(): Res<List<RecoveredRollback>, RollbackError>

    /**
     * [borrow] and one rollback in it, for `Java`: takes back what happened in [area]
     * at [since] or later.
     */
    public fun rollbackAsync(
        area: LookupArea,
        since: Instant,
        build: Consumer<RollbackSpec>,
    ): CompletableFuture<Res<RollbackApplied, RollbackError>> =
        async { borrow(area) { rollback(since) { build.accept(this) } } }

    /**
     * [rollbackAsync] of the [last] while.
     */
    public fun rollbackAsync(
        area: LookupArea,
        last: JavaDuration,
        build: Consumer<RollbackSpec>,
    ): CompletableFuture<Res<RollbackApplied, RollbackError>> = rollbackAsync(area, ago(last), build)

    /**
     * [undo], for `Java`.
     */
    public fun undoAsync(job: RollbackJobId): CompletableFuture<Res<RollbackUndone, RollbackError>> =
        async { undo(job) }

    /**
     * [undoPreview], for `Java`.
     */
    public fun undoPreviewAsync(job: RollbackJobId): CompletableFuture<Res<UndoPreview, RollbackError>> =
        async { undoPreview(job) }

    /**
     * [latest], for `Java`.
     */
    public fun latestAsync(): CompletableFuture<RollbackJobId?> = async { latest() }

    /**
     * [recovered], for `Java`.
     */
    public fun recoveredAsync(): CompletableFuture<Res<List<RecoveredRollback>, RollbackError>> =
        async { recovered() }
}

/**
 * An area borrowed for the length of a `borrow` block, and of no use after it.
 *
 * @since 1.0.x
 */
@Unstable
public interface BorrowedArea {
    /**
     * What is borrowed.
     */
    public val area: LookupArea

    /**
     * Takes back what happened in [area] at [since] or later: everything, or only [what] and what
     * [build] narrows it to.
     */
    public suspend fun rollback(
        since: Instant,
        what: What = What(),
        build: RollbackSpec.() -> Unit = {},
    ): RollbackApplied

    /**
     * Takes back the [last] while.
     */
    public suspend fun rollback(
        last: Duration,
        what: What = What(),
        build: RollbackSpec.() -> Unit = {},
    ): RollbackApplied = rollback(ago(last), what, build)
}

/**
 * What an undo would do: [blocks] is how many changes it would make.
 *
 * @since 1.0.x
 */
@Unstable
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
