package com.tracel.engine.model.log

import com.tracel.annotations.Stored

/**
 * Which primary family a shared index entry points into.
 */
@Stored
public enum class LogKind {
    TRANSACTION,
    WORLD,
}
