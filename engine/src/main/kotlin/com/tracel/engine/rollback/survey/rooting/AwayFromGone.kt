package com.tracel.engine.rollback.survey.rooting

import com.tracel.engine.rollback.plan.RollbackTarget
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SourceKind
import com.tracel.model.holder.blockPos
import com.tracel.model.world.BlockPos
import java.util.*

/**
 * A root that was a container, then got blown up, then had something else placed in the same spot
 * has nowhere sane to go back to — restoring "into" that cell would either resurrect the wrong
 * block or land in whatever replaced it. Such roots on [vanished] cells go back unattributed.
 */
public fun RollbackTarget.awayFromAirToAir(vanished: Set<BlockPos>): RollbackTarget =
    if (vanished.isEmpty()) this else unrootedWhere { home ->
        val at = home.blockPos()
        at != null && at in vanished
    }

/**
 * Same for roots at entities, standing or placed, that are [gone].
 */
public fun RollbackTarget.awayFromEntitiesGone(gone: Set<UUID>): RollbackTarget =
    if (gone.isEmpty()) this else unrootedWhere { home ->
        val uuid = (home as? HolderId.Entity)?.uuid ?: (home as? HolderId.PlacedEntity)?.uuid
        uuid != null && uuid in gone
    }

// Accounted for, without pretending there is still a home
private fun RollbackTarget.unrootedWhere(lost: (HolderId) -> Boolean): RollbackTarget {
    if (this !is RollbackTarget.PerRoot || byRoot.values.none(lost)) return this
    val next = byRoot.mapValuesTo(HashMap(byRoot.size)) { [_, home] ->
        if (lost(home)) HolderId.Source(SourceKind.UNATTRIBUTED) else home
    }
    return RollbackTarget.PerRoot(next)
}
