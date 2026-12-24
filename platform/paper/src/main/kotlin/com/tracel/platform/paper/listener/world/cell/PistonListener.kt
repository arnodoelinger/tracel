package com.tracel.platform.paper.listener.world.cell

import com.tracel.annotations.Observes
import com.tracel.annotations.Unstable
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.bridge.block.toPlacedBlockId
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.fluid.freezesWaterBeside
import com.tracel.platform.paper.cartridges.fluid.waterBeside
import com.tracel.platform.paper.cartridges.mechanics.isMovingPiston
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.redstone.RedstoneTrigger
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
    private val unit: UnitOfWork,
    private val repo: LotRepository,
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
        val by = redstoneTriggers.recentPressNear(piston.world, piston.x, piston.y, piston.z)
        val cause = if (by is HolderId.Player) CauseKind.PLAYER_ACTION else CauseKind.NATURAL
        shape.reread(ActionKind.BLOCK_CHANGE, cause, by, touched.distinct(), delayTicks = PISTON_SETTLE_TICKS) {
            !it.after.isMovingPiston()
        }
        if (blocks.isEmpty()) return

        // Farthest first or the near account merges into the still-occupied far one.
        // Relocate same tick as capture: a tick early, rollback looked one block behind.
        val ordered = blocks.sortedByDescending { it.distanceAlong(piston, direction) }
        val moves = ordered.map { it.toHolderId() to it.getRelative(direction).toHolderId() }
        val placed = ordered.map { it.toPlacedBlockId() to it.getRelative(direction).toPlacedBlockId() }

        // Owed until relocate finishes; a lookup in the window sees a half-pushed ledger
        later(piston.location) {
            owing {
                unit.atomically {
                    for ([from, to] in moves) repo.relocate(from, to)
                    for ([from, to] in placed) repo.relocate(from, to)
                }
            }
        }
    }

    private fun Block.distanceAlong(origin: Block, direction: BlockFace): Int =
        (x - origin.x) * direction.modX + (y - origin.y) * direction.modY + (z - origin.z) * direction.modZ
}
