package com.tracel.api.history


/**
 * What a block or entity record did to the thing it names.
 *
 * @since 1.0.x
 */
public enum class ActionKind {
    /**
     * A block appeared where there was none.
     */
    BLOCK_PLACE,

    /**
     * A block went away.
     */
    BLOCK_BREAK,

    /**
     * A block turned into another, or changed its state.
     */
    BLOCK_CHANGE,

    /**
     * The text of a sign changed.
     */
    SIGN_EDIT,

    /**
     * An entity appeared.
     */
    ENTITY_SPAWN,

    /**
     * An entity went away.
     */
    ENTITY_REMOVE,

    /**
     * An entity stayed, but changed.
     */
    ENTITY_CHANGE,

    /**
     * A block was clicked.
     */
    BLOCK_CLICK,

    /**
     * A block grew.
     */
    BLOCK_GROW,
}
