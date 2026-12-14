package com.tracel.engine.world

import com.tracel.engine.store.KeySet
import com.tracel.engine.store.KeyedTable
import com.tracel.model.holder.HolderId
import com.tracel.model.world.BlockPos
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
