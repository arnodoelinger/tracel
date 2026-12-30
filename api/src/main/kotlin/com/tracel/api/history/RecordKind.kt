package com.tracel.api.history


/**
 * Which kind of [HistoryRecord] a query reads.
 *
 * @since 1.0.x
 */
public enum class RecordKind {
    BLOCK,
    ENTITY,
    ITEM,
    EVENT,
}
