package com.tracel.platform.common.rollback.items

import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.common.io.attempt
import com.tracel.engine.common.io.failed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.rollback.Spill
import com.tracel.engine.model.world.BlockPos
import com.tracel.platform.common.capture.guard.FreezeGuard
import com.tracel.platform.common.capture.guard.SpawnGuard
import com.tracel.platform.common.capture.items.Experience
import com.tracel.platform.common.rollback.world.LiveEntity
import com.tracel.platform.common.rollback.world.LiveWorld
import com.tracel.platform.common.util.geometry.Place
import com.tracel.platform.common.util.whereabouts.GroundWhereabouts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.logging.Logger

/**
 * Things a restore puts on the ground, tracked so that whoever picks them up takes them
 * from the right holder.
 */
internal class Spills(
    private val scope: CoroutineScope,
    private val unit: UnitOfWork,
    private val recorder: Recorder,
    private val frozen: FreezeGuard,
    private val spawns: SpawnGuard,
    private val whereabouts: GroundWhereabouts,
) {
    private val logger = Logger.getLogger(Spills::class.java.name)
    private val recording = ConcurrentHashMap.newKeySet<Job>()

    /**
     * Drops what did not fit into [holder]. The ledger already credited it: drop
     * and record, or diamonds vanish.
     */
    fun spill(holder: HolderId, moves: Moves, world: LiveWorld, at: Place, sink: MutableCollection<Spill>) {
        if (moves.overflow.isEmpty()) return
        book(holder, at.block, moves.overflow.map { drop(holder, it, world, at) }, sink)
        moves.overflow.clear()
    }

    /**
     * Lays [stack] down, or throws it.
     */
    fun drop(holder: HolderId, stack: Stack, world: LiveWorld, at: Place, still: Boolean = false): Spill =
        tracked(holder, stack.key, stack.count, at) { world.drop(stack, at, still) }

    fun dropExperience(holder: HolderId, points: Int, world: LiveWorld, at: Place): Spill =
        tracked(holder, Experience.KEY, points, at) { world.dropExperience(points, at) }

    // Track until pickup: a blast merge swaps UUIDs, and the ledger would go on with the dead one
    private fun tracked(holder: HolderId, key: ItemKey, count: Int, at: Place, spawn: () -> LiveEntity): Spill {
        val pile = spawns.whileSpawning(spawn)
        spawns.track(pile.id)
        whereabouts.remember(pile.id, pile.place)
        return Spill(holder, HolderDelta(HolderId.ItemEntity(pile.id), key, count.toLong()), at.block)
    }

    /**
     * Books [spilled], already on the ground, as moved out of [holder].
     *
     * The piles stay frozen until the books know them.
     */
    fun book(holder: HolderId, at: BlockPos, spilled: List<Spill>, sink: MutableCollection<Spill>) {
        if (spilled.isEmpty()) return
        sink += spilled
        val piles = spilled.map { it.delta.holder }
        frozen.freeze(piles)
        val job = scope.launch {
            try {
                record(holder, at, spilled)
            } finally {
                frozen.thaw(piles)
            }
        }
        recording += job
        val _ = job.invokeOnCompletion { recording -= job }
    }

    /**
     * Waits until every spill so far is on the books.
     */
    suspend fun recorded() {
        for (job in recording.toList()) job.join()
    }

    private suspend fun record(holder: HolderId, at: BlockPos, spills: List<Spill>) {
        val flows = spills.map { Flow(it.delta.itemKey, Quantity(it.delta.delta), holder, it.delta.holder, FlowKind.MOVE) }
        attempt {
            unit.atomically { recorder.book(Deed(CauseKind.ROLLBACK, at = at), flows) { it == holder } }
        }.onFailure { logger.failed("Material spilled onto the ground, but the move could not be recorded", it) }
    }
}
