package com.tracel.engine.rollback.material

import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotId

/**
 * A tool that ended up in [holder] and should wear what its [history] says:
 * [lot] is the lot it is now, [fresh] when it is new and has no wear of its own yet.
 */
public data class WearEnd(val history: LotId, val lot: LotId, val holder: HolderId, val fresh: Boolean)
