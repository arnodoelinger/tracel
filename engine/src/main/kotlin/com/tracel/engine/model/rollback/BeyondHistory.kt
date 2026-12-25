package com.tracel.engine.model.rollback

/**
 * What a rollback does about the time before anything was logged.
 *
 * [blocks] go back to how the world was made although no history says so, [kept] stay because
 * they hold items.
 */
public data class BeyondHistory(
    public val beganAtMillis: Long,
    public val blocks: Int = 0,
    public val kept: Int = 0,
)
