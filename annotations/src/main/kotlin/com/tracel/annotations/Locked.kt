package com.tracel.annotations

/**
 * Marks a function that runs under the one lock of its class, a `ReentrantLock` or a `Mutex`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
@MustBeDocumented
public annotation class Locked
