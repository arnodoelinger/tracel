package com.tracel.platform.paper.bukkit.rollback.structure.group

import com.tracel.engine.common.io.orLog
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.leashHolder
import com.tracel.engine.model.world.entity.vehicle
import com.tracel.platform.common.util.runtime.Tried
import com.tracel.platform.common.util.runtime.Warnings
import com.tracel.platform.paper.bukkit.bridge.entity.applyLeash
import com.tracel.platform.paper.bukkit.bridge.entity.applyVehicle
import com.tracel.platform.paper.features.rollback.StructureRestorer
import org.bukkit.entity.Entity

// The other end may be in a region that is slower to finish:
// twice as long each time, 155 ticks in all.
private const val REATTACH_DELAY_TICKS = 5L
private const val REATTACH_TRIES = 5

/**
 * Link an entity to its leash holder and vehicle.
 */
internal fun Entity.linkedAsRecorded(shape: EntityShape): Boolean {
    val tied = applyLeash(shape.extras.leashHolder)
    val seated = applyVehicle(shape.extras.vehicle)
    return tied && seated
}

/**
 * Link an entity to its leash holder and vehicle.
 */
internal fun StructureRestorer.reattachLater(
    hull: Entity,
    shape: EntityShape,
    attempt: Int = 0,
) {
    runCatching {
        hull.scheduler.runDelayed(plugin, {
            if (!hull.isValid || hull.linkedAsRecorded(shape)) return@runDelayed
            if (attempt + 1 < REATTACH_TRIES) return@runDelayed reattachLater(hull, shape, attempt + 1)

            // Do not cut a working lead because a seat is still missing
            Warnings.once(logger, "link:${hull.type}") {
                val holder = shape.extras.leashHolder ?: shape.extras.vehicle
                "Restored a ${hull.type.name.lowercase()} whose leash holder or vehicle " +
                        "($holder) was not put back in time. It keeps whatever link it has."
            }
        }, {}, REATTACH_DELAY_TICKS shl attempt)
    }.orLog(Tried.SCHEDULE)
}
