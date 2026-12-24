package com.tracel.storage.capture

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.engine.capture.CaptureGate as CaptureGatePort // Lol

/**
 * What a listener actually calls. Wraps [CaptureRing] in the shapes real capture code has,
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

    override fun move(deed: Deed, item: ItemKey, count: Long, from: HolderId, to: HolderId): Boolean {
        if (deed.at != null) return change(deed, listOf(HolderDelta(from, item, -count), HolderDelta(to, item, count)))
        return ring.capturing {
            val itemId = ring.itemKeyId(item)
            val fromId = ring.holderId(from)
            val toId = ring.holderId(to)
            val byId = doer(deed)
            if (itemId == 0 || fromId == 0 || toId == 0 || byId == UNKNOWN) return false

            val claim = ring.begin(deed.cause, byId, deed.millis, 2)
            if (claim == CaptureRing.REJECTED) {
                return ring.overflow(
                    RingEvent.Items(
                        cause = deed.cause.ordinal,
                        causedBy = byId,
                        epochMillis = deed.millis,
                        holders = intArrayOf(fromId, toId),
                        itemKeys = intArrayOf(itemId, itemId),
                        amounts = longArrayOf(-count, count),
                    )
                )
            }
            ring.delta(claim, 0, fromId, itemId, -count)
            ring.delta(claim, 1, toId, itemId, count)
            ring.commit(claim, 2)
            true
        }
    }

    override fun change(deed: Deed, deltas: List<HolderDelta>): Boolean {
        if (deltas.isEmpty()) return true
        // A slot has no room for a place
        if (deed.at != null) return ring.park(deed.cause, deed.millis, PlacedDeltas(deed, deltas))
        if (deltas.size > CaptureRing.MAX_DELTAS) return false
        return ring.capturing {
            val byId = doer(deed)
            if (byId == UNKNOWN) return false
            val claim = ring.begin(deed.cause, byId, deed.millis, deltas.size)
            if (claim == CaptureRing.REJECTED) return ring.overflow(overflowedItems(deed, byId, deltas))
            for (i in deltas.indices) {
                (val holder, val itemKey, val amount = delta) = deltas[i]
                val holderId = runCatching { ring.holderId(holder) }.getOrDefault(0)
                val itemKeyId = runCatching { ring.itemKeyId(itemKey) }.getOrDefault(0)
                if (holderId == 0 || itemKeyId == 0) {
                    // Publish it anyway: an event with an unresolvable id is dropped on the drain
                    // side, and abandoning a claim would leave a hole the consumer would wait on
                    // forever.
                    ring.delta(claim, i, 0, 0, 0)
                } else {
                    ring.delta(claim, i, holderId, itemKeyId, amount)
                }
            }
            ring.commit(claim, deltas.size)
            true
        }
    }

    override fun blocks(
        deed: Deed,
        action: ActionKind,
        world: WorldId,
        edits: List<BlockEdit>,
    ): Boolean = ring.capturing {
        if (edits.isEmpty()) return true
        if (edits.size > CaptureRing.MAX_DELTAS) return false
        if (edits.any { (val before, val after) -> before.extras != null || after.extras != null }) return false

        val worldId = ring.worldId(world)
        val byId = doer(deed)
        if (worldId == 0 || byId == UNKNOWN) return false

        val befores = IntArray(edits.size)
        val afters = IntArray(edits.size)
        for (i in edits.indices) {
            befores[i] = ring.blockDataId(edits[i].before.data)
            afters[i] = ring.blockDataId(edits[i].after.data)
            if (befores[i] == 0 || afters[i] == 0) return false
        }
        val claim = ring.beginWorld(deed.cause, action, byId, deed.millis, worldId, edits.size)
        if (claim == CaptureRing.REJECTED) {
            val coordinates = IntArray(edits.size * 3)
            for (i in edits.indices) {
                coordinates[i * 3] = edits[i].at.x
                coordinates[i * 3 + 1] = edits[i].at.y
                coordinates[i * 3 + 2] = edits[i].at.z
            }
            return ring.overflow(
                RingEvent.World(
                    cause = deed.cause.ordinal,
                    causedBy = byId,
                    epochMillis = deed.millis,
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

    override fun empty(deed: Deed, from: HolderId, to: HolderId): Boolean = ring.capturing {
        val fromId = ring.holderId(from)
        val toId = ring.holderId(to)
        val byId = doer(deed)
        if (fromId == 0 || toId == 0 || byId == UNKNOWN) return false
        if (ring.release(
                cause = deed.cause,
                causedByHolderId = byId,
                epochMillis = deed.millis,
                fromHolderId = fromId,
                toHolderId = toId,
        )) return true
        ring.overflow(RingEvent.Release(
            cause = deed.cause.ordinal,
            causedBy = byId,
            epochMillis = deed.millis,
            fromHolderId = fromId,
            toHolderId = toId,
        ))
    }

    private fun doer(deed: Deed): Int {
        val by = deed.by ?: return 0
        val id = ring.holderId(by)
        return if (id == 0) UNKNOWN else id
    }

    private fun overflowedItems(deed: Deed, byId: Int, deltas: List<HolderDelta>): RingEvent.Items {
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
            cause = deed.cause.ordinal,
            causedBy = byId,
            epochMillis = deed.millis,
            holders = holders,
            itemKeys = itemKeys,
            amounts = amounts
        )
    }

    companion {
        private const val UNKNOWN = Int.MIN_VALUE
    }
}

/**
 * Deltas with a place, parked beside the ring.
 */
internal class PlacedDeltas(val deed: Deed, val deltas: List<HolderDelta>)
