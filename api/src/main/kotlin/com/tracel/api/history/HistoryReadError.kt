package com.tracel.api.history

/**
 * Why a read gave nothing back.
 *
 * @since 1.0.x
 */
public sealed interface HistoryReadError {
    /**
     * History holds no such thing.
     */
    public data object NotFound : HistoryReadError

    /**
     * The query asks something history cannot answer yet, and [reason] says what.
     *
     * @property reason what is wrong with it, as a sentence.
     */
    public data class Unsupported(public val reason: String) : HistoryReadError

    /**
     * The read itself broke, and [message] says how.
     *
     * Asking again may work.
     *
     * @property message what the failure says.
     */
    public data class Failed(public val message: String) : HistoryReadError
}
