package com.tracel.storage.spi

/**
 * [KeyValueEngine.write] refused: an I / O error stopped the engine, and it takes no writes
 * until it is opened again.
 */
class WritesStopped(val since: Long, cause: Throwable) :
    RuntimeException(
        "storage stopped taking writes after an error: ${cause.message ?: cause.javaClass.simpleName}.",
        cause
    )
