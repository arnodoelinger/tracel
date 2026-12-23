package com.tracel.storage.capture

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.capture.CaptureGate as CaptureGatePort // Lol
import com.tracel.engine.capture.PlacedDeltas
import com.tracel.model.cause.CauseKind
import com.tracel.model.flow.HolderDelta
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.model.world.ActionKind
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockEdit
import com.tracel.model.world.block.BlockEdits

/**
 * What a listener actually calls. Wraps [CaptureRing] in the five shapes real capture code has,
 * so no listener has to think about claims, slots, or publication order.
 *
 * A full ring does not lose an event: it waits outside the ring, in memory, until the drain has caught up.
 * Every one of these returns `false` when the event was dropped, which happens when that waiting room is
 * full too, or interning is saturated. A caller that wants to know can look; a caller that does not
 * is correct to ignore it, because [CaptureRing.dropped] is counting either way.
 */
@RunsOn(ThreadContext.REGION)
class CaptureGate(private val ring: CaptureRing) : CaptureGatePort {
    val dropped: Long get() = ring.dropped

    override fun move(
        cause: CauseKind,
        causedBy: HolderId?,
        epochMillis: Long,
        itemKey: ItemKey,
        from: HolderId,
        to: HolderId,
        quantity: Long,
    ): Boolean = ring.capturing {
        val itemKeyId = ring.itemKeyId(itemKey)
        val fromId = ring.holderId(from)
        val toId = ring.holderId(to)
        val causedById = causedBy?.let(ring::holderId) ?: 0
        if (causedBy != null && causedById == 0) return false
        if (itemKeyId == 0 || fromId == 0 || toId == 0) return false

        val claim = ring.begin(cause, causedById, epochMillis, 2)
        if (claim == CaptureRing.REJECTED) {
            return ring.overflow(
                RingEvent.Items(
                    cause = cause.ordinal,
                    causedBy = causedById,
                    epochMillis = epochMillis,
                    holders = intArrayOf(fromId, toId),
                    itemKeys = intArrayOf(itemKeyId, itemKeyId),
                    amounts = longArrayOf(-quantity, quantity),
                )
            )
        }
        ring.delta(claim, 0, fromId, itemKeyId, -quantity)
        ring.delta(claim, 1, toId, itemKeyId, quantity)
        ring.commit(claim, 2)
        true
    }

    override fun single(
        cause: CauseKind,
        causedBy: HolderId?,
        epochMillis: Long,
        itemKey: ItemKey,
        holder: HolderId,
        delta: Long,
    ): Boolean = ring.capturing {
        val itemKeyId = ring.itemKeyId(itemKey)
        val holderId = ring.holderId(holder)
        val causedById = causedBy?.let(ring::holderId) ?: 0
        if (causedBy != null && causedById == 0) return false
        if (itemKeyId == 0 || holderId == 0) return false

        val claim = ring.begin(
            cause = cause,
            causedByHolderId = causedById,
            epochMillis = epochMillis,
            deltaCount = 1
        )
        if (claim == CaptureRing.REJECTED) {
            return ring.overflow(
                RingEvent.Items(
                    cause = cause.ordinal,
                    causedBy = causedById,
                    epochMillis = epochMillis,
                    holders = intArrayOf(holderId),
                    itemKeys = intArrayOf(itemKeyId),
                    amounts = longArrayOf(delta),
                )
            )
        }
        ring.delta(claim, 0, holderId, itemKeyId, delta)
        ring.commit(claim, 1)
        true
    }

    override fun many(cause: CauseKind, causedBy: HolderId?, epochMillis: Long, deltas: List<HolderDelta>): Boolean = ring.capturing {
        if (deltas.isEmpty()) return true
        if (deltas.size > CaptureRing.MAX_DELTAS) return false

        val causedById = causedBy?.let(ring::holderId) ?: 0
        if (causedBy != null && causedById == 0) return false
        val claim = ring.begin(
            cause = cause,
            causedByHolderId = causedById,
            epochMillis = epochMillis,
            deltaCount = deltas.size
        )
        if (claim == CaptureRing.REJECTED) return ring.overflow(overflowedItems(cause, causedById, epochMillis, deltas))
        for (i in deltas.indices) {
            (val holder, val itemKey, val delta1 = delta) = deltas[i]
            val holderId = runCatching { ring.holderId(holder) }.getOrDefault(0)
            val itemKeyId = runCatching { ring.itemKeyId(itemKey) }.getOrDefault(0)
            if (holderId == 0 || itemKeyId == 0) {
                // Publish it anyway: an event with an unresolvable id is dropped on the drain
                // side, and abandoning a claim would leave a hole the consumer would wait on
                // forever.
                ring.delta(claim, i, 0, 0, 0)
            } else {
                ring.delta(claim, i, holderId, itemKeyId, delta1)
            }
        }
        ring.commit(claim, deltas.size)
        true
    }

    override fun blocks(
        cause: CauseKind,
        action: ActionKind,
        causedBy: HolderId?,
        epochMillis: Long,
        world: WorldId,
        edits: List<BlockEdit>,
    ): Boolean = ring.capturing {
        if (edits.isEmpty()) return true
        if (edits.size > CaptureRing.MAX_DELTAS) return false
        if (edits.any { (val before, val after) -> before.extras != null || after.extras != null }) return false

        val worldId = ring.worldId(world)
        val causedById = causedBy?.let(ring::holderId) ?: 0
        if (causedBy != null && causedById == 0) return false
        if (worldId == 0) return false

        val befores = IntArray(edits.size)
        val afters = IntArray(edits.size)
        for (i in edits.indices) {
            befores[i] = ring.blockDataId(edits[i].before.data)
            afters[i] = ring.blockDataId(edits[i].after.data)
            if (befores[i] == 0 || afters[i] == 0) return false
        }
        val claim = ring.beginWorld(cause, action, causedById, epochMillis, worldId, edits.size)
        if (claim == CaptureRing.REJECTED) {
            val coordinates = IntArray(edits.size * 3)
            for (i in edits.indices) {
                coordinates[i * 3] = edits[i].at.x
                coordinates[i * 3 + 1] = edits[i].at.y
                coordinates[i * 3 + 2] = edits[i].at.z
            }
            return ring.overflow(
                RingEvent.World(
                    cause = cause.ordinal,
                    causedBy = causedById,
                    epochMillis = epochMillis,
                    action = action.ordinal,
                    worldId = worldId,
                    coordinates = coordinates,
                    befores = befores,
                    afters = afters
                )
            )
        }
        for (i in edits.indices) {
            val edit = edits[i]
            ring.block(
                claim = claim,
                index = i,
                x = edit.at.x,
                y = edit.at.y,
                z = edit.at.z,
                beforeDataId = befores[i],
                afterDataId = afters[i]
            )
        }
        ring.commit(claim, edits.size)
        true
    }

    override fun parkedBlocks(edits: BlockEdits): Boolean = ring.park(
        cause = edits.cause,
        epochMillis = edits.epochMillis,
        payload = edits
    )

    override fun parkedDeltas(placed: PlacedDeltas): Boolean = ring.park(
        cause = placed.cause,
        epochMillis = placed.epochMillis,
        payload = placed
    )

    override fun release(
        cause: CauseKind,
        causedBy: HolderId?,
        epochMillis: Long,
        from: HolderId,
        to: HolderId
    ): Boolean = ring.capturing {
        val fromId = ring.holderId(from)
        val toId = ring.holderId(to)
        val causedById = causedBy?.let(ring::holderId) ?: 0
        if (causedBy != null && causedById == 0) return false
        if (fromId == 0 || toId == 0) return false
        if (ring.release(
                cause = cause,
                causedByHolderId = causedById,
                epochMillis = epochMillis,
                fromHolderId = fromId,
                toHolderId = toId
        )) return true
        ring.overflow(RingEvent.Release(
            cause = cause.ordinal,
            causedBy = causedById,
            epochMillis = epochMillis,
            fromHolderId = fromId,
            toHolderId = toId
        ))
    }

    private fun overflowedItems(
        cause: CauseKind,
        causedById: Int,
        epochMillis: Long,
        deltas: List<HolderDelta>,
    ): RingEvent.Items {
        val holders = IntArray(deltas.size)
        val itemKeys = IntArray(deltas.size)
        val amounts = LongArray(deltas.size)
        for (i in deltas.indices) {
            val holderId = runCatching { ring.holderId(deltas[i].holder) }.getOrDefault(0)
            val itemKeyId = runCatching { ring.itemKeyId(deltas[i].itemKey) }.getOrDefault(0)
            if (holderId == 0 || itemKeyId == 0) continue
            holders[i] = holderId
            itemKeys[i] = itemKeyId
            amounts[i] = deltas[i].delta
        }
        return RingEvent.Items(
            cause = cause.ordinal,
            causedBy = causedById,
            epochMillis = epochMillis,
            holders = holders,
            itemKeys = itemKeys,
            amounts = amounts
        )
    }
}
