package com.tracel.engine.rollback.result.outcome

/**
 * One reason to refuse before anything moves. Each check knows one thing and nothing else.
 */
public fun interface PreflightCheck<in T> {
    public fun check(subject: T): PreflightResult
}

/**
 * The first refusal any of these checks gives for [subject], or [PreflightResult.Ok].
 */
public fun <T> List<PreflightCheck<T>>.firstRefusal(subject: T): PreflightResult {
    for (check in this) {
        val result = check.check(subject)
        if (result !is PreflightResult.Ok) return result
    }
    return PreflightResult.Ok
}
