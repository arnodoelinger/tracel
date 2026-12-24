package com.tracel.engine.rollback.world

import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Filled from any region thread, read once at the end.
 */
@Suppress("JavaDefaultMethodsNotOverriddenByDelegation")
public class SharedSink<T> private constructor(
    private val queue: ConcurrentLinkedQueue<T>,
) : MutableCollection<T> by queue {
    public constructor() : this(ConcurrentLinkedQueue())

    /**
     * @return all the items in the sink.
     */
    public fun all(): List<T> = queue.toList()
}
