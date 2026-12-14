package com.tracel.platform.paper.bukkit.bridge.entity

import org.bukkit.event.entity.EntityRemoveEvent

/**
 * Maps `Paper`'s cause onto [RemovalKind].
 *
 * Unknown causes are [RemovalKind.RECORD].
 */
fun EntityRemoveEvent.Cause.kind(): RemovalKind = when (this) {
    EntityRemoveEvent.Cause.UNLOAD,
    EntityRemoveEvent.Cause.PLAYER_QUIT,
    EntityRemoveEvent.Cause.PICKUP,
    EntityRemoveEvent.Cause.MERGE,
    EntityRemoveEvent.Cause.ENTER_BLOCK,
        -> RemovalKind.IGNORE

    EntityRemoveEvent.Cause.DESPAWN
        -> RemovalKind.SCENERY_ONLY

    EntityRemoveEvent.Cause.DISCARD,
    EntityRemoveEvent.Cause.TRANSFORMATION
        -> RemovalKind.BLAMED_ONLY

    else -> RemovalKind.RECORD
}

/**
 * `true` when this removal should be a world-log row.
 *
 * Unload, quit, pickup, merge are not.
 */
fun shouldLogRemoval(cause: EntityRemoveEvent.Cause, scenery: Boolean, blamed: Boolean): Boolean =
    cause.kind().records(scenery, blamed)
