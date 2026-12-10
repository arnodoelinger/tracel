package com.tracel.engine.rollback.material

import com.tracel.model.item.ItemKey

/**
 * Per-holder apply.
 */
public sealed interface ApplyResult {
    /**
     * Result has been applied.
     */
    public data object Ok : ApplyResult

    /**
     * Result failed.
     */
    public data class Failed(val reason: String, val short: Map<ItemKey, Long>? = null) : ApplyResult

    /**
     * Queued result.
     */
    public data class Queued(val note: String) : ApplyResult
}

public val ENTITY_GONE_AT_PLAN: ApplyResult.Failed =
    ApplyResult.Failed("the entity was already gone when this rollback was planned, so nothing was taken from it")

public val ENTITY_GONE_AFTER_RESTORE: ApplyResult.Failed =
    ApplyResult.Failed("the entity was still not there after the restore should have put it back")
