package com.tracel.api.history


/**
 * What a block or entity record did to the thing it names.
 *
 * @since 1.0.x
 */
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
