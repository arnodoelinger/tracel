package com.tracel.annotations

/**
 * Marks the body of one region-bound job that runs on the tick's budget.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
@MustBeDocumented
public annotation class Throttled
