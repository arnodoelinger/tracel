package com.tracel.engine.rollback.plan.step

import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotId

/**
 * A piece of a craft's output that is destroyed by unmaking it: lot [lotId], at [holder].
 */
public data class UnmadeOutput(
    public val lotId: LotId,

    public val holder: HolderId
)
