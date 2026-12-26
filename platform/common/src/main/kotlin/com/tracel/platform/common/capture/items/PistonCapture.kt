package com.tracel.platform.common.capture.items

import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.PendingCaptures

/**
 * Accounts of blocks that a piston takes elsewhere.
 */
public class PistonCapture(private val lots: LotRepository, private val pending: PendingCaptures) {
    /**
     * [blocks] go one step along [dx], [dy], [dz], pushed or pulled by the piston [at].
     */
    public fun moved(
        at: BlockPos,
        blocks: List<BlockPos>,
        dx: Int,
        dy: Int,
        dz: Int,
    ) {
        if (blocks.isEmpty()) return
        // Farthest first or the near account merges into the still-occupied far one.
        // Relocate same tick as capture: a tick early, rollback looked one block behind.
        val ordered = blocks.sortedByDescending { (val x, val y, val z) -> (x - at.x) * dx + (y - at.y) * dy + (z - at.z) * dz }
        pending.later(at) {
            // Owed until relocate finishes; a lookup in the window sees a half-pushed ledger
            pending.write {
                for (from in ordered) {
                    val to = BlockPos(from.world, from.x + dx, from.y + dy, from.z + dz)
                    lots.relocate(HolderId.Block(from), HolderId.Block(to))
                    lots.relocate(HolderId.PlacedBlock(from), HolderId.PlacedBlock(to))
                }
            }
        }
    }
}
