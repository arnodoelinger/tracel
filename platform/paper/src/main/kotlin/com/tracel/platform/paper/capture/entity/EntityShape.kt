package com.tracel.platform.paper.capture.entity

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.platform.game.entity.toShape
import com.tracel.platform.paper.server.handle
import org.bukkit.Location
import org.bukkit.entity.Entity

/**
 * Block this entity occupies. Used as the world-log coordinate, not the exact pose.
 */
fun Entity.toBlockPos(): BlockPos = location.toBlockPos()

/**
 * The block this location is in.
 */
fun Location.toBlockPos(): BlockPos = BlockPos(WorldId(world.uid), blockX, blockY, blockZ)

/**
 * Ledger account of what this carries.
 */
fun Entity.toHolderId(): HolderId.Entity = HolderId.Entity(uniqueId)

/**
 * How this looks to history, without what it carries.
 */
fun Entity.toShape(): EntityShape = handle.toShape()
