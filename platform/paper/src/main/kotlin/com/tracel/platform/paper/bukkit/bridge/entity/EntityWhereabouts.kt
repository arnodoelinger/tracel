package com.tracel.platform.paper.bukkit.bridge.entity

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.util.whereabouts.EntityWhereabouts
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import com.tracel.platform.common.util.whereabouts.Spot
import org.bukkit.entity.Entity

/**
 * Remember the entity's current block position.
 */
fun EntityWhereabouts.remember(entity: Entity) {
    val loc = entity.location
    val world = loc.world ?: return
    remember(entity.uniqueId, HolderId.Block(WorldId(world.uid), loc.blockX, loc.blockY, loc.blockZ))
}

/**
 * Remember where [entity] is standing.
 */
@RunsOn(ThreadContext.REGION)
fun GroundWhereabouts.remember(entity: Entity) {
    val loc = entity.location
    val world = loc.world ?: return
    remember(
        uuid = entity.uniqueId,
        at = HolderId.Block(WorldId(world.uid), loc.blockX, loc.blockY, loc.blockZ),
        spot = Spot(loc.x, loc.y, loc.z),
    )
}
