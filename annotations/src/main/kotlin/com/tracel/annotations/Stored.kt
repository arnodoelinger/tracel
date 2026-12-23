package com.tracel.annotations

/**
 * An enum whose order is on disk.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
@MustBeDocumented
public annotation class Stored
