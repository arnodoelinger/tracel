package com.tracel.storage.capture

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.storage.Interning
import com.tracel.storage.codec.CaptureSlot
import com.tracel.storage.ffm.OffHeapRing
import it.unimi.dsi.fastutil.ints.IntList
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration.Companion.milliseconds

private const val APPLIED_POLL_MILLIS = 10L

/**
 * What a `Folia` region thread is allowed to do with storage: intern two ids, write 24 bytes,
 * return — and goodbye.
 *
 * ```
 * // Fetches the numeric ID for the chest from the interning cache
 * val chest = ring.holderId(chestHolder)
 *
 * // Fetches the numeric ID for the item (diamond) from the interning cache
 * val item  = ring.itemKeyId(diamond)
 *
 * // If the string / object cache is full and returns 0, exit immediately
 * if (chest == 0 || item == 0) return
 *
 * // Reserves space in the ring buffer for a header and 2 state deltas
 * val claim = ring.begin(CauseKind.MACHINE, causedBy = 0, epochMillis, deltaCount = 2)
 *
 * // If the ring buffer is full, exit immediately
 * if (claim == CaptureRing.REJECTED) return
 *
 * // Writes delta #1 directly to native memory
 * ring.delta(claim, 0, chest, item, -quantity)
 *
 * // Writes delta #2 directly to native memory
 * ring.delta(claim, 1, hopper, item, +quantity)
 *
 * // Push
 * ring.commit(claim, 2)
 * ```
 */
class CaptureRing(
    slots: Int,
    @PublishedApi internal val interning: Interning,
    overflowSlots: Int = slots * OVERFLOW_FACTOR,
) : AutoCloseable {
    private val ring = OffHeapRing(slots)

    private val overflowCapacity = overflowSlots.toLong()
    private val waiting = ConcurrentLinkedQueue<Queued>()
    private val overflowHeld = AtomicLong()
    private val overflowQueued = AtomicLong()
    private val overflowApplied = AtomicLong()
    private val lost = AtomicLong()

    private val parked = ConcurrentHashMap<Int, Any>()
    private val parkTokens = AtomicInteger()

    val dropped: Long get() = lost.get() + interning.droppedForCapacity

    val ringFull: Long get() = ring.dropped

    val backlog: Long get() = ring.claimCursor() - ring.consumerCursor() + overflowHeld.get()

    /**
     * Waits, without draining anything itself, until every slot claimed so far has been applied.
     *
     * @return whether that happened within [timeoutMs]
     */
    suspend fun awaitApplied(timeoutMs: Long): Boolean {
        val upTo = ring.claimCursor()
        val queued = overflowQueued.get()
        val deadline = System.currentTimeMillis() + timeoutMs
        while ((ring.consumerCursor() < upTo || overflowApplied.get() < queued) && System.currentTimeMillis() < deadline) {
            delay(APPLIED_POLL_MILLIS.milliseconds)
        }
        return ring.consumerCursor() >= upTo && overflowApplied.get() >= queued
    }

    /**
     * Wraps one capture: the ids it takes and the claim or overflow they end up in. IDs taken
     * outside it can outlive the generation they came from.
     */
    inline fun <T> capturing(block: () -> T): T = interning.capturing(block)

    /**
     * Numeric ID of [holder], interned on first sight. `0` if the table is full: drop the event.
     */
    @RunsOn(ThreadContext.REGION)
    fun holderId(holder: HolderId): Int = interning.holderIdForCapture(holder)

    /**
     * Numeric ID of [itemKey], interned on first sight. `0` if the table is full: drop the event.
     */
    @RunsOn(ThreadContext.REGION)
    fun itemKeyId(itemKey: ItemKey): Int = interning.itemKeyIdForCapture(itemKey)

    /**
     * Numeric ID of [world], interned on first sight. `0` if the table is full: drop the event.
     */
    @RunsOn(ThreadContext.REGION)
    fun worldId(world: WorldId): Int = interning.worldIdForCapture(world)

    /**
     * Numeric ID of [blockData], interned on first sight. `0` if the table is full: drop the event.
     */
    @RunsOn(ThreadContext.REGION)
    fun blockDataId(blockData: BlockDataKey): Int = interning.blockDataIdForCapture(blockData)

    /**
     * Claims `1 + deltaCount` contiguous slots for an item event, or [REJECTED] if the ring is full
     * or events already wait outside it — joining the ring then would reorder them. Never waits.
     *
     * Nothing is visible to the drain until [commit].
     */
    @RunsOn(ThreadContext.REGION)
    fun begin(cause: CauseKind, causedByHolderId: Int, epochMillis: Long, deltaCount: Int): Long {
        require(deltaCount in 1..MAX_DELTAS) { "An event with $deltaCount deltas does not belong in a ring slot." }
        if (overflowHeld.get() > 0) return REJECTED
        val claim = ring.claim(1 + deltaCount)
        if (claim == OffHeapRing.CLAIM_FAILED) return REJECTED
        CaptureSlot.writeHeader(
            slots = ring.payload,
            at = ring.payloadOffset(claim),
            cause = cause.ordinal,
            deltas = deltaCount,
            causedBy = causedByHolderId,
            millis = epochMillis,
        )
        return claim
    }

    /**
     * Writes delta number [index] of a claim from [begin]: [holderId] gained [delta] of [itemKeyId], negative if it lost.
     */
    @RunsOn(ThreadContext.REGION)
    fun delta(claim: Long, index: Int, holderId: Int, itemKeyId: Int, delta: Long) {
        CaptureSlot.writeDelta(
            slots = ring.payload,
            at = ring.payloadOffset(claim + 1 + index),
            holder = holderId,
            itemKey = itemKeyId,
            amount = delta
        )
    }

    /**
     * Claims `1 + count` contiguous slots for a world change, or [REJECTED] if the ring is full
     * or events already wait outside it. Never waits.
     *
     * One header for the whole event rather than one per block: an explosion is forty coordinates
     * changing for a single reason, at a single instant, in a single world.
     */
    @RunsOn(ThreadContext.REGION)
    fun beginWorld(
        cause: CauseKind,
        action: ActionKind,
        causedByHolderId: Int,
        epochMillis: Long,
        worldId: Int,
        count: Int,
    ): Long {
        require(count in 1..MAX_DELTAS) { "A world change touching $count blocks does not belong in a ring slot." }
        if (overflowHeld.get() > 0) return REJECTED
        val claim = ring.claim(1 + count)
        if (claim == OffHeapRing.CLAIM_FAILED) return REJECTED
        CaptureSlot.writeWorldHeader(
            slots = ring.payload,
            at = ring.payloadOffset(claim),
            cause = cause.ordinal,
            action = action.ordinal,
            count = count,
            causedBy = causedByHolderId,
            millis = epochMillis,
            worldId = worldId,
        )
        return claim
    }

    /**
     * One coordinate of a world change claimed by [beginWorld].
     */
    @RunsOn(ThreadContext.REGION)
    fun block(claim: Long, index: Int, x: Int, y: Int, z: Int, beforeDataId: Int, afterDataId: Int) {
        CaptureSlot.writeWorldBlock(
            slots = ring.payload,
            at = ring.payloadOffset(claim + 1 + index),
            x = x,
            y = y,
            z = z,
            before = beforeDataId,
            after = afterDataId
        )
    }

    /**
     * Enqueues "everything [fromHolderId] had gone to [toHolderId]" in one slot.
     *
     * Unlike [begin], it publishes by itself: there is no payload to wait for.
     *
     * @return `false` if the ring is full or events wait outside it, and nothing was written
     */
    @RunsOn(ThreadContext.REGION)
    fun release(
        cause: CauseKind,
        causedByHolderId: Int,
        epochMillis: Long,
        fromHolderId: Int,
        toHolderId: Int,
    ): Boolean {
        if (overflowHeld.get() > 0) return false
        val claim = ring.claim(1)
        if (claim == OffHeapRing.CLAIM_FAILED) return false
        CaptureSlot.writeRelease(
            slots = ring.payload,
            at = ring.payloadOffset(claim),
            cause = cause.ordinal,
            causedBy = causedByHolderId,
            millis = epochMillis,
            from = fromHolderId,
            to = toHolderId,
        )
        ring.publish(claim)
        return true
    }

    /**
     * Holds [payload] off the ring and puts a one-slot marker in its place, so a payload too
     * big or too odd for slots still keeps its position in the order.
     *
     * If the ring has no room the marker goes to the overflow instead, with the payload's weight.
     *
     * @return `false` if even the overflow was full, and the event was lost and counted
     */
    @RunsOn(ThreadContext.REGION)
    fun park(cause: CauseKind, epochMillis: Long, payload: Any): Boolean {
        var token = parkTokens.incrementAndGet() and Int.MAX_VALUE
        if (token == 0) token = parkTokens.incrementAndGet() and Int.MAX_VALUE
        parked[token] = payload
        val claim = if (overflowHeld.get() > 0) OffHeapRing.CLAIM_FAILED else ring.claim(1)
        if (claim == OffHeapRing.CLAIM_FAILED) {
            val weight = when (payload) {
                is BlockEdits -> payload.edits.size
                is PlacedDeltas -> payload.deltas.size
                else -> 0
            } + 1L
            val marker = RingEvent.Release(
                cause = cause.ordinal,
                causedBy = 0,
                epochMillis = epochMillis,
                fromHolderId = PARKED,
                toHolderId = token
            )
            val queued = overflow(marker, weight)
            if (!queued) parked.remove(token)
            return queued
        }
        CaptureSlot.writeRelease(
            slots = ring.payload,
            at = ring.payloadOffset(claim),
            cause = cause.ordinal,
            causedBy = 0,
            millis = epochMillis,
            from = PARKED,
            to = token
        )
        ring.publish(claim)
        return true
    }

    /**
     * Payload first, header last: a published header is a promise that the whole event is there.
     *
     * Works for both event shapes — deltas and world blocks are the same run of slots behind the
     * same header, and publication order is the only thing that makes either safe to read.
     */
    @RunsOn(ThreadContext.REGION)
    fun commit(claim: Long, count: Int) {
        for (i in count downTo 1) ring.publish(claim + i)
        ring.publish(claim)
    }

    /**
     * Holds [event] outside the ring, to be applied after everything in it. Never waits.
     *
     * @return `false` if what already waits is as much as may, and the event was lost and counted
     */
    @RunsOn(ThreadContext.REGION)
    internal fun overflow(event: RingEvent, weight: Long = weightOf(event)): Boolean {
        var held = overflowHeld.get()
        while (true) {
            if (held + weight > overflowCapacity) {
                lost.incrementAndGet()
                return false
            }
            if (overflowHeld.compareAndSet(held, held + weight)) break
            held = overflowHeld.get()
        }
        overflowQueued.incrementAndGet()
        waiting.add(Queued(event, weight))
        return true
    }

    // region Storage thread only

    internal val payload get() = ring.payload

    private class Queued(val event: RingEvent, val weight: Long)

    internal class TakenOverflow(val events: List<RingEvent>, val weight: Long)

    override fun close() {
        ring.close()
    }

    /**
     * Whether events wait outside the ring, which new events then join, so that order holds.
     */
    internal fun hasOverflow(): Boolean = overflowHeld.get() > 0

    /**
     * The oldest events waiting outside the ring, if the ring itself is empty: they came after everything in it.
     * They stay where they are until [releaseOverflow], so a batch that never lands is read again.
     */
    internal fun takeOverflow(max: Int): TakenOverflow? {
        if (waiting.isEmpty() || ring.claimCursor() > ring.consumerCursor()) return null
        val events = ArrayList<RingEvent>()
        var weight = 0L
        for (queued in waiting) {
            if (events.size >= max) break
            events += queued.event
            weight += queued.weight
        }
        return if (events.isEmpty()) null else TakenOverflow(events, weight)
    }

    internal fun releaseOverflow(taken: TakenOverflow) {
        repeat(taken.events.size) { waiting.poll() }
        overflowHeld.addAndGet(-taken.weight)
        overflowApplied.addAndGet(taken.events.size.toLong())
    }

    internal fun overflowQueuedTotal(): Long = overflowQueued.get()

    internal fun overflowAppliedTotal(): Long = overflowApplied.get()

    internal fun consumerCursor(): Long = ring.consumerCursor()

    internal fun claimCursor(): Long = ring.claimCursor()

    internal fun isPublished(sequence: Long): Boolean = ring.isPublished(sequence)

    internal fun payloadOffset(sequence: Long): Long = ring.payloadOffset(sequence)

    internal fun releaseSlots(upTo: Long) = ring.release(upTo)

    internal fun parked(token: Int): Any? = parked[token]

    internal fun forgetParked(tokens: IntList) {
        for (i in tokens.indices) parked.remove(tokens.getInt(i))
    }

    // endregion

    companion {
        const val REJECTED = -1L
        const val MAX_DELTAS = 4095
        const val OVERFLOW_FACTOR = 16

        private fun weightOf(event: RingEvent): Long = 1L + when (event) {
            is RingEvent.Items -> event.holders.size
            is RingEvent.World -> event.befores.size
            is RingEvent.Release -> 0
        }

        internal const val PARKED = 0
    }
}
