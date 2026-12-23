package com.tracel.annotations

/**
 * What a Minecraft update can quietly break.
 */
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
    AnnotationTarget.FIELD,
)
@Retention(AnnotationRetention.SOURCE)
@MustBeDocumented
public annotation class Unstable
