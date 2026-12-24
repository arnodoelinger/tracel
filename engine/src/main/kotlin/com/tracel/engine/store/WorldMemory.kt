package com.tracel.engine.store

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import java.util.UUID

/**
 * What a block remembers, keyed by where it stands.
 */
public typealias BlockNotes = KeyedTable<BlockPos, Int>

/**
 * Where a dropped item last touched the ground, so a rollback can drop it back in the right place.
 */
public typealias GroundPositions = KeyedTable<HolderId.ItemEntity, HolderId.Block>

/**
 * Which booked entities are still in the world.
 */
public typealias LiveEntities = KeySet<UUID>
