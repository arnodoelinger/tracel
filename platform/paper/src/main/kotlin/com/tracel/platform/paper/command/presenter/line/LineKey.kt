package com.tracel.platform.paper.command.presenter.line

/**
 * What stacking looks at in a line, and nothing else.
 */
internal class LineKey(
    override val millis: Long,
    override val key: Any,
    override val visit: Long?,
    override val counted: Boolean,
    override val pairs: Boolean,
) : Stackable
