package com.tracel.api.write

import com.tracel.api.result.Result

/**
 * Changing the world without history, for a plugin granted `quiet`.
 *
 * @since 1.0.x
 */
public interface QuietWrites {
    /**
     * Runs [action] on this thread with logging off for what it does to the world.
     *
     * Warning: history gets a hole there. A later rollback will not undo what was done,
     * nor know it was.
     *
     * It must not suspend or hand work to another thread: only what happens inside,
     * right here, goes unlogged.
     *
     * Fails with [WriteError.Revoked] when the connection is closed; [action] is not run then.
     * What [action] throws is thrown on.
     *
     * @param action the changes to keep out of history.
     *
     * @return what [action] returned.
     */
    public fun <T> quietly(action: () -> T): Result<T, WriteError>
}
