package com.tracel.platform.common.capture.blame

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId

/**
 * [CauseKind.PLAYER_ACTION] when somebody [by] is behind it, [otherwise] when nobody is.
 */
public fun causeOr(by: Any?, otherwise: CauseKind): CauseKind =
    if (by != null) CauseKind.PLAYER_ACTION else otherwise

/**
 * What a change comes of when [who] is behind it, or nobody is.
 */
public fun causeBy(who: HolderId?): CauseKind = when (who) {
    null -> CauseKind.NATURAL
    is HolderId.Player -> CauseKind.PLAYER_ACTION
    else -> CauseKind.ENTITY_ACTION
}
