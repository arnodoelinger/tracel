package com.tracel.engine.store.admin

/**
 * The history is encrypted, and there is no key that opens it.
 */
public class HistoryLocked(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
