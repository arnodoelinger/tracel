package com.tracel.engine.model.world

import com.tracel.annotations.Stored

/**
 * What a world change did to the thing it names.
 */
@Stored
public enum class ActionKind {
    BLOCK_PLACE,
    BLOCK_BREAK,
    BLOCK_CHANGE,
    SIGN_EDIT,
    ENTITY_SPAWN,
    ENTITY_REMOVE,
    ENTITY_CHANGE,
    BLOCK_CLICK,
    BLOCK_GROW,
}
