package com.tracel.platform.paper.features.addon

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.rollback.PreflightResult
import com.tracel.engine.model.rollback.Unreachable

/**
 * A container whose addon is gone cannot be put back, and putting back everything else
 * would leave the rollback half done.
 *
 * So nothing is.
 */
internal fun preflightAddons(
    deltas: Map<HolderId, Map<ItemKey, Long>>,
    known: (HolderId.Custom) -> Boolean = { it.kind in Extensions.live.holders },
): PreflightResult {
    val orphan = deltas.keys.filterIsInstance<HolderId.Custom>().firstOrNull { !known(it) } ?: return PreflightResult.Ok
    return Unreachable(orphan, "the addon that keeps ${orphan.kind} is not installed.")
}
