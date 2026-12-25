package com.tracel.platform.common.command.developer

import com.tracel.engine.store.admin.StoreWorkbench
import com.tracel.platform.common.command.tree.Caller

/**
 * What a platform lets a developer do with a running server.
 */
public interface DeveloperDesk {
    /**
     * Whether `Tracel` is running. If it is not, it can only be started.
     */
    public val running: Boolean

    /**
     * Does [work] with the store once everything is written, then tells [caller] it is [done].
     */
    public fun settle(caller: Caller, done: String, work: suspend StoreWorkbench.() -> Unit)

    /**
     * Starts or stops `Tracel`. [done] gets what went wrong, `null` if nothing.
     */
    public fun switch(on: Boolean, done: (Throwable?) -> Unit)
}
