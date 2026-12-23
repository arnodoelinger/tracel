package com.tracel.annotations

/**
 * One thread at a time may write to it, and it takes no lock of its own to make sure.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
@MustBeDocumented
public annotation class SingleWriter
