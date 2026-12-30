package com.tracel.api.result

import java.util.function.Consumer

/**
 * What a call gave back: [Ok] with a value or [Error] with the reason.
 *
 * Example:
 * ```
 * when (val got = rollbacks.undo(job)) {
 *     is Result.Ok -> say("Done!")
 *     is Result.Error -> say("No: ${got.error}.")
 * }
 * ```
 *
 * @param T what a call that worked gives back.
 * @param E why a call may not work.
 *
 * @since 1.0.x
 */
public sealed interface Result<out T, out E> {
    /**
     * [onOk], for `Java`.
     *
     * @param action what to do with the value.
     *
     * @return this result, unchanged.
     */
    public fun ifOk(action: Consumer<in @UnsafeVariance T>): Result<T, E> = onOk(action::accept)

    /**
     * [onError], for `Java`.
     *
     * @param action what to do with the error.
     *
     * @return this result, unchanged.
     */
    public fun ifError(action: Consumer<in @UnsafeVariance E>): Result<T, E> = onError(action::accept)

    /**
     * It worked.
     *
     * @property value what the call gave back.
     */
    public data class Ok<out T>(public val value: T) : Result<T, Nothing>

    /**
     * It didn't work, and [error] says why.
     *
     * Nothing was changed unless [error] says otherwise.
     *
     * @property error why it did not work.
     */
    public data class Error<out E>(public val error: E) : Result<Nothing, E>
}

/**
 * `true` for [Result.Ok].
 *
 * @since 1.0.x
 */
public val Result<*, *>.isOk: Boolean get() = this is Result.Ok

/**
 * The value, or `null` on [Result.Error].
 *
 * @since 1.0.x
 */
public fun <T> Result<T, *>.getOrNull(): T? = (this as? Result.Ok)?.value

/**
 * The error, or `null` on [Result.Ok].
 *
 * @since 1.0.x
 */
public fun <E> Result<*, E>.errorOrNull(): E? = (this as? Result.Error)?.error

/**
 * The value, or what [fallback] makes of the error.
 *
 * @param fallback makes a value of the error; it may also return from the calling function.
 *
 * @since 1.0.x
 */
public inline fun <T, E> Result<T, E>.getOrElse(fallback: (E) -> T): T = when (this) {
    is Result.Ok -> value
    is Result.Error -> fallback(error)
}

/**
 * The value, or a [TracelException] carrying the error.
 *
 * For code that would rather crash than think.
 *
 * @throws TracelException on [Result.Error].
 *
 * @since 1.0.x
 */
public fun <T> Result<T, *>.orThrow(): T = when (this) {
    is Result.Ok -> value
    is Result.Error -> throw TracelException(error)
}

/**
 * Turns the value, leaves an error alone.
 *
 * @param transform makes the new value of the old one.
 *
 * @since 1.0.x
 */
public inline fun <T, R, E> Result<T, E>.map(transform: (T) -> R): Result<R, E> = when (this) {
    is Result.Ok -> Result.Ok(transform(value))
    is Result.Error -> this
}

/**
 * Turns the error, leaves a value alone.
 *
 * @param transform makes the new error of the old one.
 *
 * @since 1.0.x
 */
public inline fun <T, E, F> Result<T, E>.mapError(transform: (E) -> F): Result<T, F> = when (this) {
    is Result.Ok -> this
    is Result.Error -> Result.Error(transform(error))
}

/**
 * The next step, taken only when this one worked.
 *
 * @param next the step to take with the value.
 *
 * @return what [next] gave back, or the error of this one.
 *
 * @since 1.0.x
 */
public inline fun <T, R, E> Result<T, E>.andThen(next: (T) -> Result<R, E>): Result<R, E> = when (this) {
    is Result.Ok -> next(value)
    is Result.Error -> this
}

/**
 * Runs [action] on the value, if there is one.
 *
 * @param action what to do with the value.
 *
 * @return this result, unchanged.
 *
 * @since 1.0.x
 */
public inline fun <T, E> Result<T, E>.onOk(action: (T) -> Unit): Result<T, E> = also { if (it is Result.Ok) action(it.value) }

/**
 * Runs [action] on the error, if there is one.
 *
 * @param action what to do with the error.
 *
 * @return this result, unchanged.
 *
 * @since 1.0.x
 */
public inline fun <T, E> Result<T, E>.onError(action: (E) -> Unit): Result<T, E> = also { if (it is Result.Error) action(it.error) }

/**
 * Thrown by [orThrow]; [error] is what [Result.Error] held.
 *
 * @property error what went wrong, usually one of the API's error types.
 *
 * @since 1.0.x
 */
public class TracelException(public val error: Any?) : RuntimeException(error.toString())

/**
 * Result scope: [bind] hands back the value or leaves the block with the error.
 *
 * A scope lives as long as its block.
 *
 * @param E the error the block may end with.
 *
 * @since 1.0.x
 */
public class ResultScope<E> @PublishedApi internal constructor() {
    @PublishedApi
    internal var ended: Boolean = false

    /**
     * The value of an [Result.Ok], or the end of the block with this [Result.Error].
     *
     * @return the value.
     */
    public fun <T> Result<T, E>.bind(): T = when (this) {
        is Result.Ok -> value
        is Result.Error -> fail(error)
    }

    /**
     * Leaves the block with [error].
     *
     * @param error what the whole block answers with.
     *
     * @throws IllegalStateException when the block has already ended.
     */
    public fun fail(error: E): Nothing {
        check(!ended) { "This result { } block has already ended; its scope does not outlive it." }
        throw ShortCircuit(this, error)
    }
}

/**
 * How [ResultScope.fail] leaves its block.
 *
 * @since 1.0.x
 */
@PublishedApi
internal class ShortCircuit(val scope: ResultScope<*>, val error: Any?) : RuntimeException(null, null, false, false)

/**
 * Runs [block], ending early with the first error it [ResultScope.bind]s or [ResultScope.fail]s.
 *
 * Example:
 * ```
 * val undone = result {
 *     val preview = rollbacks.undoPreview(job).bind()
 *     if (preview.blocks > 10_000) fail(RollbackError.Unsupported("too big"))
 *     rollbacks.undo(job).bind()
 * }
 * ```
 *
 * @param block the steps to take.
 *
 * @return what [block] returned, or the error that ended it.
 *
 * @since 1.0.x
 */
@Suppress("UNCHECKED_CAST")
public inline fun <T, E> result(block: ResultScope<E>.() -> T): Result<T, E> {
    val scope = ResultScope<E>()
    return try {
        Result.Ok(scope.block())
    } catch (short: ShortCircuit) {
        if (short.scope !== scope) throw short
        Result.Error(short.error as E)
    } finally {
        scope.ended = true
    }
}
