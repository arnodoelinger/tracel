package com.tracel.plugin.api.addon

import com.tracel.engine.rollback.result.outcome.PreflightResult
import com.tracel.engine.rollback.result.outcome.Unreachable
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey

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
