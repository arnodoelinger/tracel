package com.tracel.platform.common.rollback.structure

import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.leashHolder
import com.tracel.engine.model.world.entity.vehicle
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.short
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.common.util.runtime.Warnings

// The other end may be in a region that is slower to finish:
// twice as long each time, 155 ticks in all.
private const val REATTACH_DELAY_TICKS = 5L
private const val REATTACH_TRIES = 5

/**
 * Link an entity to its leash holder and vehicle.
 */
internal fun LiveEntity.linkedAsRecorded(shape: EntityShape): Boolean {
    val tied = tie(shape.extras.leashHolder)
    val seated = seat(shape.extras.vehicle)
    return tied && seated
}

internal fun StructureRestorer.reattachLater(hull: LiveEntity, shape: EntityShape, attempt: Int = 0) {
    runCatching {
        hull.later(REATTACH_DELAY_TICKS shl attempt) {
            if (!hull.isHere || hull.linkedAsRecorded(shape)) return@later
            if (attempt + 1 < REATTACH_TRIES) return@later reattachLater(hull, shape, attempt + 1)
            // Do not cut a working lead because a seat is still missing
            Warnings.once(logger, "link:${hull.type.value}") {
                val holder = shape.extras.leashHolder ?: shape.extras.vehicle
                "Restored a ${hull.type.short} whose leash holder or vehicle ($holder) was not put back in time. " +
                        "It keeps whatever link it has."
            }
        }
    }.orLog(Tried.SCHEDULE)
}
