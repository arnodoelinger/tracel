package com.tracel.api.history

/**
 * Which kind of [HistoryRecord] a query reads.
 *
 * @since 1.0.x
 */
public enum class RecordKind {
    /**
     * Blocks changing, as [BlockRecord].
     */
    BLOCK,

    /**
     * Entities changing, as [EntityRecord].
     */
    ENTITY,

    /**
     * Items moving, as [ItemFlow].
     */
    ITEM,

    /**
     * What was said and done, as [EventRecord]. Left out unless asked for.
     */
    EVENT,
}
