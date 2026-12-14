package com.tracel.plugin.bukkit.rollback.material.spill

import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.Flow
import com.tracel.model.flow.FlowKind
import com.tracel.model.holder.HolderId
import com.tracel.model.item.Quantity
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.platform.failure.attempt
import com.tracel.plugin.bukkit.rollback.material.item.Moves
import com.tracel.plugin.listener.support.drop.dropTracked
import com.tracel.plugin.rollback.MaterialRestorer
import com.tracel.engine.rollback.material.spill.Spill
import com.tracel.platform.failure.messageOrName
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.bukkit.Location
import org.bukkit.World
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Level

private val spillRecords = ConcurrentHashMap.newKeySet<Job>()

/**
 * Overflow onto the ground at [at], tracked. Ledger already credited the chest;
 * drop + record or diamonds vanish. Caller is already on the region.
 *
 * Recorded now.
 */
internal fun MaterialRestorer.spillInRegion(
    holder: HolderId,
    moves: Moves,
    world: World,
    at: Location,
    sink: MutableCollection<Spill>
) {
    if (moves.overflow.isEmpty()) return
    val where = BlockPos(WorldId(world.uid), at.blockX, at.blockY, at.blockZ)
    val spilled =
        moves.overflow.map { [itemKey, stack] -> Spill(holder, services.dropTracked(stack, itemKey, world, at), where) }
    sink += spilled
    recordSpilled(holder, where, spilled)
}

/**
 * Books piles already on the ground as moved out of [holder]; [recordSpills]
 * waits for it.
 *
 * Called on the region that just spawned them, and the piles stay frozen until
 * the books know them.
 */
internal fun MaterialRestorer.recordSpilled(holder: HolderId, where: BlockPos, spilled: List<Spill>) {
    if (spilled.isEmpty()) return
    val piles = spilled.map { it.delta.holder }
    services.listeners.frozen.freeze(piles)
    val recording = services.scope.launch {
        try {
            recordSpillGroup(holder, where, spilled)
        } finally {
            services.listeners.frozen.thaw(piles)
        }
    }
    spillRecords += recording
    recording.invokeOnCompletion { spillRecords -= recording }
}

/**
 * Waits until every spill so far is on the books.
 */
internal suspend fun recordSpills(sink: Collection<Spill>) {
    if (sink.isEmpty()) return
    for (recording in spillRecords.toList()) recording.join()
}

private suspend fun MaterialRestorer.recordSpillGroup(holder: HolderId, at: BlockPos, spills: List<Spill>) {
    val flows = spills.map { Flow(it.delta.itemKey, Quantity(it.delta.delta), holder, it.delta.holder, FlowKind.MOVE) }
    attempt {
        services.atomically {
            services.capturing.capture.recordDirect(
                flows,
                System.currentTimeMillis(),
                CauseKind.ROLLBACK,
                null,
                at
            ) { it == holder }
        }
    }.onFailure {
        logger.log(Level.WARNING, "Material spilled onto the ground, but the move could not be recorded (${it.messageOrName()}).", it)
    }
}
