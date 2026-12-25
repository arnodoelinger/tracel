package com.tracel.platform.common.util.concurrent

/**
 * A flag that is set for the thread running a block, and for no other.
 *
 * Nested blocks keep the outer one set.
 *
 * `Folia`: a region is one thread at a time, and the events a block fires run inside it.
 */
public class ThreadFlag {
    private val state = ThreadLocal.withInitial { false }

    public val isSet: Boolean get() = state.get()

    /**
     * Runs [action] with the flag set, and puts it back as it was afterwards.
     */
    public fun <T> during(action: () -> T): T {
        val previous = enter()
        try {
            return action()
        } finally {
            leave(previous)
        }
    }

    /**
     * Sets the flag. Pass what this returns to [leave].
     */
    public fun enter(): Boolean {
        val previous = state.get()
        state.set(true)
        return previous
    }

    /**
     * Puts the flag back to what [enter] returned.
     */
    public fun leave(previous: Boolean) {
        state.set(previous)
    }
}
