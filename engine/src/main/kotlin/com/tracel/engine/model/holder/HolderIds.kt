package com.tracel.engine.model.holder

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import java.util.*

/**
 * Where this holder sits, when it sits anywhere a block does.
 */
public fun HolderId.blockPos(): BlockPos? = when (this) {
    is HolderId.AtBlock -> pos
    is HolderId.Entity,
    is HolderId.PlacedEntity,
    is HolderId.ItemEntity,
    is HolderId.Player,
    is HolderId.PlayerStash,
    is HolderId.Source,
    is HolderId.Sink,
    is HolderId.Escrow,
    is HolderId.Plugin,
    is HolderId.Custom,
        -> null
}

/**
 * The block this holder sits in, as a holder of its own.
 */
public fun HolderId.toBlockHolder(): HolderId.Block? = blockPos()?.let(HolderId::Block)

/**
 * Which world this holder is in, when it names one.
 */
public fun HolderId.worldId(): WorldId? = when (this) {
    is HolderId.AtBlock -> world
    is HolderId.Entity,
    is HolderId.PlacedEntity,
    is HolderId.ItemEntity,
    is HolderId.Player,
    is HolderId.PlayerStash,
    is HolderId.Source,
    is HolderId.Sink,
    is HolderId.Escrow,
    is HolderId.Plugin,
    is HolderId.Custom,
        -> null
}

/**
 * The entity this holder is about, when it is one that can simply stop existing.
 */
public fun HolderId.entityUuid(): UUID? = when (this) {
    is HolderId.Entity -> uuid
    is HolderId.PlacedEntity -> uuid
    is HolderId.ItemEntity -> uuid
    is HolderId.AtBlock,
    is HolderId.Player,
    is HolderId.PlayerStash,
    is HolderId.Source,
    is HolderId.Sink,
    is HolderId.Escrow,
    is HolderId.Plugin,
    is HolderId.Custom,
        -> null
}

/**
 * Whether this holder is an entity a rollback may find gone.
 *
 * @see entityUuid
 */
public fun HolderId.namedByEntity(): Boolean = entityUuid() != null

/**
 * Whether this holder puts the transaction it appears in on the spatial index without help.
 */
public fun HolderId.carriesCoordinates(): Boolean = this is HolderId.AtBlock
