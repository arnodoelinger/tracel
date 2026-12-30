package com.tracel.api.scrub

import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.ReadSpec
import com.tracel.api.history.RecordFilter
import com.tracel.api.history.ago
import com.tracel.api.internal.async
import com.tracel.api.result.Result
import com.tracel.api.world.LookupArea
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import kotlin.time.Duration
import java.time.Duration as JavaDuration

/**
 * Showing a player the past, scrolled with the mouse wheel (what [`/tracel scrub`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#225-scrub)
 * does).
 *
 * Only that player sees it.
 *
 * Example:
 * ```
 * scrubbing.scrub(moderator.uniqueId, spawn.around(50), last = 1.hours) {
 *     what { exceptNatural() }
 * }
 * ```
 *
 * @since 1.0.x
 */
public interface Scrubbing {
    /**
     * Whether [player] is in the past right now.
     *
     * @param player the player to ask about.
     */
    public fun isScrubbing(player: UUID): Boolean

    /**
     * Reads the block changes [query] finds and lets [player] scroll through them.
     * A scrub they were in ends.
     *
     * The area has to be in the player's world. All of its history may take a while to
     * read; [progress] hears how many changes are read so far, and cancelling calls it off.
     *
     * Only block changes are shown, whatever kinds of record [query] names.
     *
     * Fails with:
     * - [ScrubError.Offline] when the player is not online, or left meanwhile;
     * - [ScrubError.NoArea] when [query] covers the whole server;
     * - [ScrubError.OtherWorld] when its area is not in the player's world;
     * - [ScrubError.NothingToShow] when no block change matches;
     * - [ScrubError.Unreadable] when history could not be read;
     * - [ScrubError.Revoked] when the connection is closed.
     *
     * @param player who gets to see it.
     * @param query where, when and which changes to show.
     * @param progress called as records are read, with how many there are so far.
     *
     * @return how many steps there are to scroll.
     */
    public suspend fun scrub(
        player: UUID,
        query: HistoryQuery,
        progress: (changes: Long) -> Unit = {},
    ): Result<Int, ScrubError>

    /**
     * [scrub] of what happened inside [where].
     *
     * @param player who gets to see it.
     * @param where the area to show, in the player's world.
     * @param last how far back to go, or `null` for all history.
     * @param what which changes to show.
     * @param build narrows it further.
     *
     * @return how many steps there are to scroll.
     *
     * @throws IllegalArgumentException when [last] is not positive.
     */
    public suspend fun scrub(
        player: UUID,
        where: LookupArea,
        last: Duration? = null,
        what: RecordFilter = RecordFilter(),
        build: ReadSpec.() -> Unit = {},
    ): Result<Int, ScrubError> = scrub(player, ReadSpec(last?.let(::ago), what).apply(build).of(where))

    /**
     * Shows [player] the present again. `false` if they were in it already.
     *
     * @param player who to bring back.
     */
    public fun end(player: UUID): Boolean

    /**
     * [scrub], for `Java`.
     *
     * @param player who gets to see it.
     * @param where the area to show, in the player's world.
     * @param last how far back to go.
     * @param build narrows it further.
     *
     * @return completes with what [scrub] returns.
     */
    public fun scrubAsync(
        player: UUID,
        where: LookupArea,
        last: JavaDuration,
        build: Consumer<ReadSpec>,
    ): CompletableFuture<Result<Int, ScrubError>> =
        async { scrub(player, ReadSpec(ago(last)).also(build::accept).of(where)) }
}
