package com.tracel.engine.model.holder

/**
 * This holder for people to read, as far as it can be told without the game.
 */
public fun HolderId.plain(): String = when (this) {
    is HolderId.AtBlock -> "Block at $x, $y, $z"
    is HolderId.Player -> "Player $uuid"
    is HolderId.PlayerStash -> "Stash of $uuid"
    is HolderId.ItemEntity -> "Item on the ground"
    is HolderId.Entity, is HolderId.PlacedEntity -> "Entity ${entityUuid()}"
    is HolderId.Custom -> "$kind $id"
    else -> toString()
}
