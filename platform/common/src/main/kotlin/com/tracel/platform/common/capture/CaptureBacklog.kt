package com.tracel.platform.common.capture

/**
 * What was captured and is still on its way into history.
 */
public interface CaptureBacklog {
    public val owed: Int

    /**
     * Waits for what is owed now. Says whether all of it made it.
     */
    public suspend fun await(timeoutMillis: Long): Boolean

    /**
     * Writes everything captured before this call. Says whether all of it made it.
     */
    public suspend fun flush(): Boolean

    /**
     * Forgets what is kept in memory of a history that is gone.
     */
    public fun forgetAll()
}
