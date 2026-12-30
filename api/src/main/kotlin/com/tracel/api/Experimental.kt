package com.tracel.api

/**
 * Part of the API that may still change or go away.
 *
 * @since 1.0.x
 */
@RequiresOptIn(
    message = "This part of the Tracel API is experimental: it may change without any warning.",
    level = RequiresOptIn.Level.WARNING,
)
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.TYPEALIAS,
)
@MustBeDocumented
public annotation class Experimental
