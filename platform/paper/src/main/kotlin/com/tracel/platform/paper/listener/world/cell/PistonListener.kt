package com.tracel.platform.paper.listener.world.cell

import com.tracel.annotations.Observes
import com.tracel.annotations.Unstable
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.SignalCell
import com.tracel.platform.common.capture.items.PistonCapture
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.signalAt
import com.tracel.platform.game.block.isPushed
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.freezesWaterBeside
import com.tracel.platform.paper.listener.support.waterBeside
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.block.toBlockPos
import com.tracel.platform.paper.server.handle
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent

@Unstable
private const val PISTON_SETTLE_TICKS = 3L

/**
 * Piston listener.
 */
class PistonListener(
    capture: EventCapture,
    private val pistons: PistonCapture,
) : TracelListener(capture) {
    @Observes
    fun onExtend(event: BlockPistonExtendEvent) = moved(event.block, event.blocks, event.direction)

    @Observes
    fun onRetract(event: BlockPistonRetractEvent) = moved(event.block, event.blocks, event.direction)

    private fun moved(piston: Block, blocks: List<Block>, direction: BlockFace) {
        val facing = (piston.blockData as? Directional)?.facing ?: direction
        val frozen = blocks.filter { it.type.freezesWaterBeside() }.flatMap { it.getRelative(direction).waterBeside() }
        val touched = buildList {
            addAll(blocks)
            blocks.mapTo(this) { it.getRelative(direction) }
            add(piston)
            add(piston.getRelative(facing))
            addAll(frozen)
        }
        val signal = piston.world.handle.signalAt(piston.at)
        if (signal != null) for (block in touched) SignalCell.passed(block.toBlockPos(), signal)
        val by = signal?.by
        val cause = if (by is HolderId.Player) CauseKind.PLAYER_ACTION else CauseKind.NATURAL
        shape.reread(Reason(ActionKind.BLOCK_CHANGE, cause, by), touched.distinct(), delayTicks = PISTON_SETTLE_TICKS) {
            BlockStates.of(it.after.data.value)?.isPushed != true
        }
        pistons.moved(
            at = piston.toBlockPos(),
            blocks = blocks.map { it.toBlockPos() },
            dx = direction.modX,
            dy = direction.modY,
            dz = direction.modZ,
        )
    }
}
