package com.tracel.api

/**
 * Keeps the blocks of a tree apart: inside `how` nothing of `what` can be called by mistake.
 *
 * @since 1.0.x
 */
@Unstable
@DslMarker
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS)
public annotation class TracelDsl
