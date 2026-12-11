package com.tracel.engine.rollback.material.spill

import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Where spills of one restore are dropped, from any region thread, to be recorded once at the end.
 */
@Suppress("JavaDefaultMethodsNotOverriddenByDelegation")
public class SpillSink private constructor(
    private val queue: ConcurrentLinkedQueue<Spill>,
) : MutableCollection<Spill> by queue {
    public constructor() : this(ConcurrentLinkedQueue())

    public fun all(): List<Spill> = queue.toList()
}
