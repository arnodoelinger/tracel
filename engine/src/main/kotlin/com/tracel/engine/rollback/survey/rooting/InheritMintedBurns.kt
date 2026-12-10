package com.tracel.engine.rollback.survey.rooting

import com.tracel.model.holder.HolderId
import com.tracel.model.lot.LotId

/**
 * For every lot still sitting in a "sink" (something the item was consumed into,
 * e.g. fire), walk up its split ancestry via [parentOf] until an ancestor rooted
 * at a "source" turns up, and inherit that "source" instead of the container.
 *
 * That way the burned half vanishes on undo like it should, while a genuinely real
 * lot (never touched by a "source") keeps its real root untouched.
 */
public fun MutableMap<LotId, HolderId>.inheritMintedBurns(
    sittingAt: Map<LotId, HolderId>,
    parentOf: Map<LotId, LotId>,
) {
    for (lot in keys.toList()) {
        if (sittingAt[lot] !is HolderId.Sink) continue
        var id = lot
        val seen = HashSet<LotId>()
        while (seen.add(id)) {
            val origin = this[id]
            if (origin is HolderId.Source) {
                this[lot] = origin
                break
            }
            id = parentOf[id] ?: break
        }
    }
}
