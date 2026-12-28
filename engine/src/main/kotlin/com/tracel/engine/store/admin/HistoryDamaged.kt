package com.tracel.engine.store.admin

import java.nio.file.Path

/**
 * [file] of the database is gone or cannot be read, and there is no copy of it.
 */
public class HistoryDamaged(public val file: Path, public val problem: String, cause: Throwable? = null) :
    IllegalStateException("The database is damaged: $file. $problem.", cause)
