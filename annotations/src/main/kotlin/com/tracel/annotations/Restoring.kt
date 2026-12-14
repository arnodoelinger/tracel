package com.tracel.annotations

/**
 * With [Throttled]: the turn writes the world as part of a restore, so it raises the
 * self-write flag and the listeners leave what it writes alone.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
@MustBeDocumented
public annotation class Restoring
