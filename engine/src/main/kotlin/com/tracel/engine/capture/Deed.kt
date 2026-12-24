package com.tracel.engine.capture

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos

/**
 * Why something happened, by whom, where and when.
 */
public class Deed(
    public val cause: CauseKind,
    public val by: HolderId? = null,
    public val at: BlockPos? = null,
    public val millis: Long = System.currentTimeMillis(),
) {
    /**
     * The world had it all along and nobody noticed.
     */
    public fun unseen(): Deed = Deed(
        cause = CauseKind.NATURAL,
        at = at,
        millis = millis - 1,
    )

    override fun toString(): String = "$cause by ${by ?: "nobody"} at ${at ?: "an unknown place"}"
}
