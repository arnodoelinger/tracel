package com.tracel.platform.game

import com.tracel.engine.model.world.WorldId
import com.tracel.platform.common.util.geometry.Place
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.entity.Entity
import net.minecraft.world.phys.Vec3
import com.tracel.engine.model.world.BlockPos as Cell

public val ServerLevel.worldId: WorldId get() = host.idOf(this)

/**
 * How history calls the block [at] in this world.
 */
public fun ServerLevel.cell(at: BlockPos): Cell = Cell(worldId, at.x, at.y, at.z)

public fun ServerLevel.origin(at: Vec3): Place = Place(worldId, at.x, at.y, at.z)

public val Entity.origin: Place get() = (level() as ServerLevel).origin(position())
