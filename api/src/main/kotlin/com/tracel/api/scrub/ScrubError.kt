package com.tracel.api.scrub

import com.tracel.api.history.HistoryReadError

/**
 * Why a scrub did not start.
 *
 * @since 1.0.x
 */
public sealed interface ScrubError {
    /**
     * The connection is closed.
     */
    public data object Revoked : ScrubError

    /**
     * The player is gone.
     */
    public data object Offline : ScrubError

    /**
     * The whole server was asked for, and a scrub shows one world.
     */
    public data object NoArea : ScrubError

    /**
     * The area is in another world than the player.
     */
    public data object OtherWorld : ScrubError

    /**
     * No block changes match.
     */
    public data object NothingToShow : ScrubError

    /**
     * History could not be read, and [error] says why.
     *
     * @property error why the read failed.
     */
    public data class Unreadable(public val error: HistoryReadError) : ScrubError
}
