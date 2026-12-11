package com.tracel.storage.capture

import com.tracel.storage.codec.CaptureSlot

/**
 * One published ring event, copied off the `mmap`. Slots will go back immediately.
 *
 * IDs are intern numbers. [CaptureDrainer] resolves them on the storage thread.
 */
internal sealed interface RingEvent {
    val cause: Int
    val causedBy: Int
    val epochMillis: Long

    /**
     * Item changes: parallel arrays, [holders]`[i]` gained [amounts]`[i]` of [itemKeys]`[i]`, negative if it lost.
     */
    class Items(
        override val cause: Int,
        override val causedBy: Int,
        override val epochMillis: Long,
        val holders: IntArray,
        val itemKeys: IntArray,
        val amounts: LongArray,
    ) : RingEvent

    /**
     * Everything [fromHolderId] had went to [toHolderId]. When [fromHolderId] is [CaptureRing.PARKED],
     * [toHolderId] is not a holder but the token of a payload held by [CaptureRing.park].
     */
    class Release(
        override val cause: Int,
        override val causedBy: Int,
        override val epochMillis: Long,
        val fromHolderId: Int,
        val toHolderId: Int,
    ) : RingEvent

    /**
     * Block changes in one world, one reason, one instant. Parallel arrays again: block `i` sits at
     * [coordinates]`[3i..3i+2]` as x, y, z, and went from data id [befores]`[i]` to [afters]`[i]`.
     */
    class World(
        override val cause: Int,
        override val causedBy: Int,
        override val epochMillis: Long,
        val action: Int,
        val worldId: Int,
        val coordinates: IntArray,
        val befores: IntArray,
        val afters: IntArray,
    ) : RingEvent
}

/**
 * Events copied out of the ring, and the cursor to release once they are durable.
 */
internal class Collected(val events: List<RingEvent>, val end: Long)

/**
 * Copies up to [maxBatch] published events off the ring without releasing them: a batch that never
 * commits is read again, not lost. One consumer at a time; the [CaptureDrainer] serialises it.
 *
 * Stops at the first slot that is not published yet — a claimed event is not an event until its header is.
 *
 * @throws IllegalStateException if a slot where an event should start holds anything else
 */
internal fun CaptureRing.collectPublished(maxBatch: Int): Collected {
    val out = ArrayList<RingEvent>()
    var cursor = consumerCursor()
    val payload = payload

    while (out.size < maxBatch) {
        if (!isPublished(cursor)) break
        val at = payloadOffset(cursor)
        when (val type = CaptureSlot.type(payload, at)) {
            CaptureSlot.RELEASE -> {
                out += RingEvent.Release(
                    CaptureSlot.Release.cause[payload, at].toInt(),
                    CaptureSlot.Release.causedBy[payload, at],
                    CaptureSlot.Release.epochMillis[payload, at],
                    CaptureSlot.Release.from[payload, at],
                    CaptureSlot.Release.to[payload, at],
                )
                cursor += 1
            }

            CaptureSlot.HEADER -> {
                val count = CaptureSlot.Header.deltaCount[payload, at]
                val holders = IntArray(count)
                val itemKeys = IntArray(count)
                val amounts = LongArray(count)
                for (i in 0 until count) {
                    val slot = payloadOffset(cursor + 1 + i)
                    holders[i] = CaptureSlot.Delta.holderId[payload, slot]
                    itemKeys[i] = CaptureSlot.Delta.itemKeyId[payload, slot]
                    amounts[i] = CaptureSlot.Delta.delta[payload, slot]
                }
                out += RingEvent.Items(
                    CaptureSlot.Header.cause[payload, at].toInt(),
                    CaptureSlot.Header.causedBy[payload, at],
                    CaptureSlot.Header.epochMillis[payload, at],
                    holders,
                    itemKeys,
                    amounts,
                )
                cursor += 1L + count
            }

            CaptureSlot.WORLD_HEADER -> {
                val count = CaptureSlot.WorldHeader.count[payload, at]
                val coordinates = IntArray(count * 3)
                val befores = IntArray(count)
                val afters = IntArray(count)
                for (i in 0 until count) {
                    val slot = payloadOffset(cursor + 1 + i)
                    coordinates[i * 3] = CaptureSlot.WorldBlock.x[payload, slot]
                    coordinates[i * 3 + 1] = CaptureSlot.WorldBlock.y[payload, slot]
                    coordinates[i * 3 + 2] = CaptureSlot.WorldBlock.z[payload, slot]
                    befores[i] = CaptureSlot.WorldBlock.before[payload, slot]
                    afters[i] = CaptureSlot.WorldBlock.after[payload, slot]
                }
                out += RingEvent.World(
                    CaptureSlot.WorldHeader.cause[payload, at].toInt(),
                    CaptureSlot.WorldHeader.causedBy[payload, at],
                    CaptureSlot.WorldHeader.epochMillis[payload, at],
                    CaptureSlot.WorldHeader.action[payload, at].toInt(),
                    CaptureSlot.WorldHeader.worldId[payload, at],
                    coordinates,
                    befores,
                    afters,
                )
                cursor += 1L + count
            }

            else -> error("Ring slot $cursor holds type $type where an event was expected; the ring is corrupt.")
        }
    }

    return Collected(out, cursor)
}
