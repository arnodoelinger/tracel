package com.tracel.platform.paper.capture

import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.capture.items.HullCapture
import com.tracel.platform.common.capture.items.PlacedCapture
import com.tracel.platform.common.capture.material.MaterialCapture
import com.tracel.platform.common.capture.material.Pockets
import com.tracel.platform.paper.bukkit.ledger.cargoSlots
import com.tracel.platform.paper.capture.items.BlockChest
import com.tracel.platform.paper.capture.items.hull
import com.tracel.platform.paper.capture.items.pockets
import com.tracel.platform.paper.listener.support.drop.TrackedDrops
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.entity.Entity
import org.bukkit.entity.Player

/**
 * What a listener hands its findings to.
 *
 * - [shape] is world (blocks / entities, never items)
 * - [material] is lots between holders
 */
class EventCapture internal constructor(
    val shape: ShapeCapture,
    val material: MaterialCapture,
    private val pending: PaperCaptures,
    private val drops: TrackedDrops,
    private val selfManagedWorld: SelfManagedWorldGuard,
) {
    val restoring: Boolean get() = selfManagedWorld.isRestoring

    /**
     * Schedules [work] on the region that owns [at] and makes flush wait for it.
     */
    fun later(at: Location, ticks: Long = 1L, work: () -> Unit) = pending.later(at, ticks, work)

    /**
     * Schedules [work] on the scheduler of [entity] and makes flush wait for it.
     */
    fun later(entity: Entity, ticks: Long = 1L, work: () -> Unit) = pending.later(entity, ticks, work = work)

    /**
     * Storage-thread [work] a flush must wait for.
     */
    fun owing(work: suspend () -> Unit) {
        pending.launch { work() }
    }

    internal fun pockets(player: Player): Pockets = player.pockets(pending)

    internal fun hull(entity: Entity): HullCapture.Hull = entity.hull(pending, drops)

    /**
     * [block] as something that keeps items, or `null` if it is not.
     */
    internal fun chest(block: Block): PlacedCapture.Chest? = block.cargoSlots()?.let { BlockChest(block, it, drops) }
}
