package com.tracel.platform.fabric.capture.block

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.Owed
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.WorldCapture
import com.tracel.platform.fabric.server.cell
import com.tracel.platform.fabric.server.worldId
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.state.BlockState

/**
 * Why a block changed. Changes that belong to one moment share its [millis].
 */
internal data class Reason(
    val action: ActionKind,
    val cause: CauseKind,
    val by: HolderId?,
    val millis: Long? = null,
)

/**
 * What changed in this tick: a line for each block, whatever it went through meanwhile.
 *
 * Whoever waits for [pending] waits for the tick to end too.
 */
internal class Journal(private val writes: WorldCapture, private val pending: PendingCaptures) {
    private val pages = LinkedHashMap<Page, LinkedHashMap<BlockPos, Line>>()
    private val reasons = HashMap<Place, Reason>()
    private val pushed = HashMap<Place, Pushed>()
    private var open: Owed? = null
    private var since = 0L

    private data class Place(val level: ServerLevel, val at: BlockPos)

    private data class Page(val level: ServerLevel, val reason: Reason)

    private class Line(val before: BlockShape, var after: BlockState)

    private class Pushed(val before: BlockShape, val reason: Reason)

    /**
     * The block [at] looked like [before] and is [after], for this [reason].
     *
     * One that a piston took along is written once it arrives, for the reason it left.
     */
    fun add(
        level: ServerLevel,
        at: BlockPos,
        before: BlockShape,
        after: BlockState,
        reason: Reason?,
    ) {
        val place = Place(level, at.immutable())
        val push = pushed.remove(place)
        val why = push?.reason ?: reason ?: return
        val was = push?.before ?: before
        if (after.isPushed) {
            pushed[place] = Pushed(was, why)
            return
        }
        // Two reasons for one block must keep their order
        if (reasons[place].let { it != null && it != why }) flush()
        if (open == null) {
            open = pending.owe()
            since = System.currentTimeMillis()
        }
        reasons[place] = why
        pages.getOrPut(Page(level, why)) { LinkedHashMap() }.getOrPut(place.at) { Line(was, after) }.after = after
    }

    /**
     * Whether the block [at] is on its way with a piston.
     */
    fun awaits(level: ServerLevel, at: BlockPos): Boolean = pushed.isNotEmpty() && Place(level, at) in pushed

    /**
     * Hands everything to history.
     */
    fun flush() {
        val owed = open ?: return
        open = null
        owed.run {
            for ([page, lines] in pages) {
                writes.edits(
                    action = page.reason.action,
                    cause = page.reason.cause,
                    causedBy = page.reason.by,
                    world = page.level.worldId,
                    edits = lines.map { [at, line] -> BlockEdit(page.level.cell(at), line.before, shapeOf(page.level, at, line.after)) },
                    epochMillis = page.reason.millis ?: since,
                )
            }
            pages.clear()
            reasons.clear()
        }
    }

    // A sign gets its text only once it stands
    private fun shapeOf(level: ServerLevel, at: BlockPos, state: BlockState): BlockShape =
        if (state.hasBlockEntity() && level.getBlockState(at) == state) BlockShapes.at(level, at) else BlockShapes.of(state)
}
