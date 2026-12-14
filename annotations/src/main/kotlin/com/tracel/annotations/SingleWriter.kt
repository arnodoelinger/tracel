package com.tracel.annotations

/**
 * In-memory port: one thread may mutate.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
@MustBeDocumented
public annotation class SingleWriter
