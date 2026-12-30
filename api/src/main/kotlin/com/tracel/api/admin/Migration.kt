package com.tracel.api.admin

import com.tracel.api.result.Result
import java.time.Instant

/**
 * A foreign history that can be moved over, found on this server.
 *
 * @since 1.0.x
 */
public interface MigrationSource {
    /**
     * Where it lives, as the admin should read it.
     */
    override fun toString(): String
}

/**
 * What moving a [MigrationSource] over would do, without doing it.
 *
 * @since 1.0.x
 */
public data class MigrationOutlook(
    /**
     * Rows still to read.
     */
    public val rowsLeft: Long,

    /**
     * The span the source covers, when it says.
     */
    public val span: Pair<Instant, Instant>?,
)

/**
 * How a migration ended.
 *
 * @property stopped whether it was asked to stop before the end; the next run carries on.
 * @property tookMillis how long it took, in milliseconds.
 * @property rows how many rows of the source were read.
 * @property taken how many records were made of them.
 * @property skipped how many rows had nothing to take.
 * @property oldest when the oldest record taken is from, or `null` when none was.
 * @property newest when the newest record taken is from, or `null` when none was.
 *
 * @since 1.0.x
 */
public data class MigrationOutcome(
    public val stopped: Boolean,
    public val tookMillis: Long,
    public val rows: Long,
    public val taken: Long,
    public val skipped: Long,
    public val oldest: Instant?,
    public val newest: Instant?,
)

/**
 * Moving what [`CoreProtect`](https://github.com/PlayPro/CoreProtect) recorded under what is recorded here.
 *
 * Nothing is replaced, and running twice takes nothing twice.
 *
 * See [migration](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#253-migration) for
 * the command that does the same.
 *
 * @since 1.0.x
 */
public interface Migration {
    /**
     * The `CoreProtect` database on this server, or [AdminError.NoSource].
     */
    public fun locate(): Result<MigrationSource, AdminError>

    /**
     * What [source] holds that has not been moved yet.
     *
     * @param source what [locate] found.
     *
     * @return how much is left and what time it covers.
     */
    public suspend fun outlook(source: MigrationSource): Result<MigrationOutlook, AdminError>

    /**
     * Moves what is left of [source], a batch at a time; what is taken stays,
     * and the next run carries on.
     *
     * Being asked to stop is not an error: the outcome then says [MigrationOutcome.stopped].
     *
     * Fails with:
     * - [AdminError.Busy] when a purge, import or migration is running already;
     * - [AdminError.NoRoom] when the database numbers its own history from the very start;
     * - [AdminError.Revoked] when the connection is closed;
     * - [AdminError.Failed] when it broke.
     *
     * @param source what [locate] found.
     * @param stop asked between batches; `true` ends the run there.
     * @param onStart called once, before anything is read.
     * @param onWait called when a rollback is in the way.
     * @param progress called as it goes, with rows done and rows in all.
     *
     * @return how it went.
     */
    public suspend fun run(
        source: MigrationSource,
        stop: () -> Boolean,
        onStart: () -> Unit = {},
        onWait: () -> Unit = {},
        progress: (done: Long, of: Long) -> Unit = { _, _ -> },
    ): Result<MigrationOutcome, AdminError>
}
