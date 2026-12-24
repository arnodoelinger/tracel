package com.tracel.api.scrub

import com.tracel.api.Unstable
import com.tracel.api.history.HistoryQuery
import com.tracel.api.history.Reading
import com.tracel.api.history.What
import com.tracel.api.history.ago
import com.tracel.api.internal.async
import com.tracel.api.result.Res
import com.tracel.api.world.LookupArea
import org.bukkit.entity.Player
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import kotlin.time.Duration
import java.time.Duration as JavaDuration

/**
 * Showing a player the past, scrolled with the mouse wheel (what `/tracel scrub` does).
 *
 * Only that player sees it.
 *
 * Example:
 * ```
 * scrubbing.scrub(moderator, spawn.around(50), last = 1.hours) {
 *     what { exceptNatural() }
 * }
 * ```
 *
 * @since 1.0.x
 */
@Unstable
public interface Scrubbing {
    /**
     * Whether [player] is in the past right now.
     */
    public fun isScrubbing(player: Player): Boolean

    /**
     * Reads the block changes [query] finds and lets [player] scroll through them.
     * A scrub they were in ends.
     *
     * The area has to be in the player's world. All of its history may take a while to
     * read; [progress] hears how many changes are read so far, and cancelling calls it off.
     *
     * @return how many steps there are to scroll
     */
    public suspend fun scrub(
        player: Player,
        query: HistoryQuery,
        progress: (changes: Long) -> Unit = {},
    ): Res<Int, ScrubError>

    /**
     * [scrub] of what happened inside [where].
     */
    public suspend fun scrub(
        player: Player,
        where: LookupArea,
        last: Duration? = null,
        what: What = What(),
        build: Reading.() -> Unit = {},
    ): Res<Int, ScrubError> = scrub(player, Reading(last?.let(::ago), what).apply(build).of(where))

    /**
     * Shows [player] the present again. `false` if they were in it already.
     */
    public fun end(player: Player): Boolean

    /**
     * [scrub], for `Java`.
     */
    public fun scrubAsync(
        player: Player,
        where: LookupArea,
        last: JavaDuration,
        build: Consumer<Reading>,
    ): CompletableFuture<Res<Int, ScrubError>> =
        async { scrub(player, Reading(ago(last)).also(build::accept).of(where)) }
}
