package com.tracel.platform.paper.listener.world.cell

import com.tracel.annotations.Observes
import com.tracel.annotations.Unstable
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.items.PistonCapture
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.fluid.freezesWaterBeside
import com.tracel.platform.paper.cartridges.fluid.waterBeside
import com.tracel.platform.paper.cartridges.mechanics.isMovingPiston
import com.tracel.platform.paper.listener.TracelListener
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
    private val redstoneTriggers: RedstoneTrigger,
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
        val by = redstoneTriggers.recentPressNear(piston.toBlockPos())
        val cause = if (by is HolderId.Player) CauseKind.PLAYER_ACTION else CauseKind.NATURAL
        shape.reread(ActionKind.BLOCK_CHANGE, cause, by, touched.distinct(), delayTicks = PISTON_SETTLE_TICKS) {
            !it.after.isMovingPiston()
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
