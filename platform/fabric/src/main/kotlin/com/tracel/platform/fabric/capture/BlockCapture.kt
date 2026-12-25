package com.tracel.platform.fabric.capture

import com.tracel.engine.capture.CaptureGate
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.fabric.server.worldId
import com.tracel.platform.fabric.server.worldName
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import com.tracel.engine.model.world.BlockPos as Cell

/**
 * Writes what players do to blocks into history. What the [gate] has no room for goes
 * to [spill].
 *
 * Only the state of a block: the text of a sign or what is in a chest is not taken yet.
 */
internal class BlockCapture(
    private val gate: CaptureGate,
    private val logging: LoggingSettings,
    private val ignored: Ignored,
    private val spill: (BlockEdits) -> Unit,
) {
    private val shapes = ConcurrentHashMap<BlockState, BlockShape>()

    /**
     * The block [at] was [before], and [player] made it [after].
     */
    fun changed(
        level: ServerLevel,
        at: BlockPos,
        before: BlockState,
        after: BlockState,
        player: UUID,
    ) {
        if (!logging.at(level.worldName).blocks || ignored.player(player)) return
        val world = level.worldId
        val edit = BlockEdit(Cell(world, at.x, at.y, at.z), shapeOf(before), shapeOf(after))
        if (ignored.edit(edit)) return
        val action = when {
            after.isAir || after.block is LiquidBlock -> ActionKind.BLOCK_BREAK
            before.canBeReplaced() -> ActionKind.BLOCK_PLACE
            else -> ActionKind.BLOCK_CHANGE
        }
        val deed = Deed(CauseKind.PLAYER_ACTION, HolderId.Player(player))
        val edits = listOf(edit)
        if (gate.blocks(deed, action, world, edits)) return

        val batch = BlockEdits(
            action = action,
            cause = deed.cause,
            causedBy = deed.by,
            epochMillis = deed.millis,
            edits = edits,
        )
        if (!gate.parkedBlocks(batch)) spill(batch)
    }

    private fun shapeOf(state: BlockState): BlockShape =
        shapes.computeIfAbsent(state) { BlockShape(BlockDataKey(BlockStateParser.serialize(it))) }
}
