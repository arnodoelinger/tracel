package com.tracel.engine.rollback.material.deltas

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.rollback.material.deltas.Deltas
import java.util.UUID

/**
 * Hulls the ledger will fill.
 */
public fun hullsFilledBy(deltas: Deltas): Set<UUID> = hullsWhere(deltas) { it > 0L }

/**
 * Hulls this job withdraws from.
 */
public fun hullsEmptiedBy(deltas: Deltas): Set<UUID> = hullsWhere(deltas) { it < 0L }

private fun hullsWhere(deltas: Deltas, moves: (Long) -> Boolean): Set<UUID> =
    deltas.asSequence()
        .filter { [_, moved] -> moved.values.any(moves) }
        .mapNotNull { [holder, _] -> (holder as? HolderId.Entity)?.uuid }
        .toHashSet()
