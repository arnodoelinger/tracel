package com.tracel.engine.rollback.structure

import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Where steps that must wait for another turn are dropped, from any region thread.
 */
@Suppress("JavaDefaultMethodsNotOverriddenByDelegation")
public class StepSink private constructor(
    private val queue: ConcurrentLinkedQueue<StructureStep>,
) : MutableCollection<StructureStep> by queue {
    public constructor() : this(ConcurrentLinkedQueue())

    public fun all(): List<StructureStep> = queue.toList()
}
