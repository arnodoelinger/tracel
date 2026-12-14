package com.tracel.platform.paper.command.action.support

import com.tracel.api.history.HistoryCursor

/**
 * A place in a walk a later walk can start from.
 */
internal class Checkpoint(val emitted: Long, val cursors: List<HistoryCursor?>, val ghosts: StackGhosts) {
    val base: Long get() = ghosts.made
}
