package com.tracel.platform.paper.bukkit.rollback.structure.group

import com.tracel.model.world.entity.EntityShape
import com.tracel.model.world.entity.leashHolder
import com.tracel.model.world.entity.vehicle
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.paper.bukkit.bridge.entity.applyLeash
import com.tracel.platform.paper.bukkit.bridge.entity.applyVehicle
import com.tracel.platform.paper.rollback.StructureRestorer
import com.tracel.platform.paper.util.runtime.Tried
import com.tracel.platform.paper.util.runtime.Warnings
import org.bukkit.entity.Entity

private const val REATTACH_DELAY_TICKS = 5L // TODO: leave 5L?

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
) {
    runCatching {
        hull.scheduler.runDelayed(services.plugin, {
            if (!hull.isValid || hull.linkedAsRecorded(shape)) return@runDelayed

            // Do not cut a working lead because a seat is still missing
            Warnings.once(logger, "link:${hull.type}") {
                val holder = shape.extras.leashHolder ?: shape.extras.vehicle
                "Restored a ${hull.type.name.lowercase()} whose leash holder or vehicle " +
                        "($holder) was not put back in time. It keeps whatever link it has."
            }
        }, {}, REATTACH_DELAY_TICKS)
    }.orLog(Tried.SCHEDULE)
}
