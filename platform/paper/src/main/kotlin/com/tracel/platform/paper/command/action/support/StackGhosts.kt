package com.tracel.platform.paper.command.action.support

/**
 * What a stacker still has open at one moment of its walk.
 */
internal class StackGhosts(
    val made: Long,
    val cells: List<Ghost>,
    val halves: List<Ghost>,
    val visits: Map<Long, Long>,
) {
    /**
     * One open stack, as far as taking lines goes.
     */
    class Ghost(val key: Any, val oldest: Long, val first: Long, val visit: Long?, val counted: Boolean, val group: Long)
}
