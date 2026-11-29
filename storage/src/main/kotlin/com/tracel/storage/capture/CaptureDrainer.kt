package com.tracel.storage.capture

import com.tracel.engine.balance.InventoryDelta
import com.tracel.engine.capture.PlacedDeltas
import com.tracel.engine.world.edit.BlockEdit
import com.tracel.engine.world.edit.BlockEdits
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.world.ActionKind
import com.tracel.model.world.BlockPos
import com.tracel.model.world.block.BlockShape
import com.tracel.platform.io.reason
import com.tracel.storage.Interning
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.spi.WritesStopped
import it.unimi.dsi.fastutil.ints.IntArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.time.Duration.Companion.milliseconds

/** Drains the capture ring and turns it back into ledger work. */
class CaptureDrainer(
    private val storage: TracelStorage,
    private val ring: CaptureRing,
    private val interning: Interning,
    private val maxBatch: Int = DEFAULT_MAX_BATCH,
    private val idleMillis: Long = DEFAULT_IDLE_MILLIS,
    private val sink: suspend (List<InventoryDelta>, Long, CauseKind, HolderId?) -> Unit,
    private val releaseSink: suspend (HolderId, HolderId, Long, CauseKind, HolderId?) -> Unit,
    private val worldSink: suspend (BlockEdits) -> Unit,
    private val placedSink: suspend (PlacedDeltas) -> Unit = { sink(it.deltas, it.epochMillis, it.cause, it.causedBy) },
    private val rawWorldSink: (suspend (RawBlockEdits) -> Unit)? = null,
) {
    private val logger = Logger.getLogger(CaptureDrainer::class.java.name)
    private val drainedEvents = AtomicLong(0)
    private val drainedBatches = AtomicLong(0)
    private val rejected = AtomicLong(0)
    private val draining = Mutex()
    private var fenceDue = false

    @Volatile
    private var retireFence = 0L

    /** Events successfully applied. Together with [CaptureRing.dropped], the whole capture story. */
    val events: Long get() = drainedEvents.get()

    /** Events the ledger refused — untracked material, almost always. */
    val refused: Long get() = rejected.get()

    /**
     * Runs until the scope is canceled.
     *
     * Cancellation works because the loop only ever suspends in [delay] and in the unit of work,
     * both of which are cancellable, and because it never holds a cursor or a write batch open
     * across a suspension point that could be canceled mid-flight.
     */
    fun start(scope: CoroutineScope): Job = scope.launch(storage.dispatcher) {
        var waiting = false
        while (isActive) {
            val drained = try {
                drainOnce().also {
                    if (waiting) logger.info("Capture caught up.")
                    waiting = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: WritesStopped) {
                if (!waiting) logger.warning("Capture is on hold until storage writes again. Events are queued.")
                waiting = true
                delay(STOPPED_RETRY_MILLIS.milliseconds)
                continue
            } catch (e: Throwable) {
                // If the drain loop dies because of one corrupted batch, the whole
                // capture pipeline goes up in flames. Log it, skip it, and move on.
                logger.log(Level.SEVERE, "Capture batch failed to write (${e.reason()}). Retrying.", e)
                0
            }
            if (drained == 0) delay(idleMillis.milliseconds)
        }
    }

    /**
     * One pass of drain.
     *
     * @return how many events it applied. Exposed so tests can drain deterministically.
     */
    suspend fun drainOnce(): Int = draining.withLock {
        // Whoever else wanted a pass (a flush, the shutdown) waits here: the ring has exactly one
        // consumer, and two of them applied the same events twice.
        withContext(NonCancellable) { drainLocked() }
    }

    /**
     * Drains until everything claimed before the call has been applied, [timeoutMs] at most.
     *
     * @return whether it got that far.
     */
    suspend fun drainThrough(timeoutMs: Long = DEFAULT_FLUSH_MILLIS): Boolean {
        val upTo = ring.claimCursor()
        val deadline = System.currentTimeMillis() + timeoutMs
        val queued = ring.overflowQueuedTotal()
        while ((ring.consumerCursor() < upTo || ring.overflowAppliedTotal() < queued) &&
            System.currentTimeMillis() < deadline
        ) {
            // Nothing published yet means a producer is between claim and publish: give it a moment
            if (drainOnce() == 0) delay(1.milliseconds)
        }
        return ring.consumerCursor() >= upTo && ring.overflowAppliedTotal() >= queued
    }

    private suspend fun drainLocked(): Int {
        // A capture that took its IDs before the swap may claim after it: the fence waits for it to land
        if (fenceDue && interning.quiescent()) {
            retireFence = ring.claimCursor()
            fenceDue = false
        }
        // Events waiting outside the ring still hold the ids of this generation: retiring them would lose the events
        if (!fenceDue && ring.consumerCursor() >= retireFence && !ring.hasOverflow() && interning.retireProvisional()) {
            fenceDue = true
        }
        val collected = ring.collectPublished(maxBatch)

        // The ring first: whatever waits outside it came after everything in it
        val overflowed = if (collected.events.isEmpty()) ring.takeOverflow(maxBatch) else null
        val events = overflowed?.events ?: collected.events
        if (events.isEmpty()) return 0

        val unparked = IntArrayList()
        storage.batched {
            for (event in events) {
                if (event is RingEvent.Release && event.fromHolderId == CaptureRing.PARKED) {
                    unparked.add(event.toHolderId)
                    val parked = ring.parked(event.toHolderId) ?: continue
                    val mark = storage.read { mark() }
                    try {
                        when (parked) {
                            is BlockEdits -> worldSink(parked)
                            is PlacedDeltas -> placedSink(parked)
                        }
                        storage.read { release(mark) }
                        drainedEvents.incrementAndGet()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        storage.read { rollbackTo(mark) }
                        rejected.incrementAndGet()
                        val level = if (e is IllegalStateException) Level.FINE else Level.WARNING
                        logger.log(level, "Parked capture did not apply (${e.reason()}). Skipped.", e)
                    }
                    continue
                }
                // A savepoint per event, so one impossible withdrawal unwinds itself and leaves
                // the other 9421 events in this batch alone.
                val mark = storage.read { mark() }
                try {
                    apply(event)
                    storage.read { release(mark) }
                    drainedEvents.incrementAndGet()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    storage.read { rollbackTo(mark) }
                    rejected.incrementAndGet()
                    val level = if (e is IllegalStateException) Level.FINE else Level.WARNING
                    logger.log(level, "Captured event did not apply to the ledger (${e.reason()}). Skipped.", e)
                }
            }
        }
        // Released only now
        if (overflowed != null) ring.releaseOverflow(overflowed) else ring.releaseSlots(collected.end)
        ring.forgetParked(unparked)
        drainedBatches.incrementAndGet()
        return events.size
    }

    private suspend fun apply(event: RingEvent) {
        val cause = CauseKind.entries[event.cause]
        when (event) {
            is RingEvent.World -> {
                if (rawWorldSink != null) {
                    val raw = storage.read { resolveRaw(this, event) }
                    if (raw != null) rawWorldSink(raw)
                    return
                }
                val edits = storage.read { resolve(this, event) }
                if (edits.isNotEmpty()) {
                    worldSink(
                        BlockEdits(ActionKind.entries[event.action], cause, causedBy(event), event.epochMillis, edits)
                    )
                }
            }

            is RingEvent.Release -> {
                val from = storage.read { resolveHolder(this, event.fromHolderId) } ?: return
                val to = storage.read { resolveHolder(this, event.toHolderId) } ?: return
                releaseSink(from, to, event.epochMillis, cause, causedBy(event))
            }

            is RingEvent.Items -> {
                val deltas = storage.read { resolve(this, event) }
                if (deltas.isNotEmpty()) sink(deltas, event.epochMillis, cause, causedBy(event))
            }
        }
    }

    private fun resolveHolder(unit: StorageUnit, id: Int): HolderId? {
        val real = interning.canonical(unit, id)
        return if (real == 0) null else interning.resolveHolder(unit, real)
    }

    private fun resolve(unit: StorageUnit, event: RingEvent.World): List<BlockEdit> {
        val worldId = interning.canonical(unit, event.worldId)
        if (worldId == 0) return emptyList()
        val world = interning.resolveWorld(unit, worldId)

        val edits = ArrayList<BlockEdit>(event.befores.size)
        for (i in event.befores.indices) {
            val before = interning.canonical(unit, event.befores[i])
            val after = interning.canonical(unit, event.afters[i])
            if (before == 0 || after == 0) continue
            edits += BlockEdit(
                BlockPos(world, event.coordinates[i * 3], event.coordinates[i * 3 + 1], event.coordinates[i * 3 + 2]),
                BlockShape(interning.resolveBlockData(unit, before)),
                BlockShape(interning.resolveBlockData(unit, after)),
            )
        }
        return edits
    }

    private fun resolveRaw(unit: StorageUnit, event: RingEvent.World): RawBlockEdits? {
        val worldId = interning.canonical(unit, event.worldId)
        if (worldId == 0) return null
        val n = event.befores.size
        val coordinates = IntArray(n * 3)
        val befores = IntArray(n)
        val afters = IntArray(n)
        var count = 0
        for (i in 0 until n) {
            val before = interning.canonical(unit, event.befores[i])
            val after = interning.canonical(unit, event.afters[i])
            if (before == 0 || after == 0 || before == after) continue
            coordinates[count * 3] = event.coordinates[i * 3]
            coordinates[count * 3 + 1] = event.coordinates[i * 3 + 1]
            coordinates[count * 3 + 2] = event.coordinates[i * 3 + 2]
            befores[count] = before
            afters[count] = after
            count++
        }
        if (count == 0) return null
        val causedById = if (event.causedBy == 0) 0 else interning.canonical(unit, event.causedBy)
        return RawBlockEdits(
            ActionKind.entries[event.action], CauseKind.entries[event.cause], causedById, event.epochMillis,
            worldId, coordinates, befores, afters, count,
        )
    }

    private fun resolve(unit: StorageUnit, event: RingEvent.Items): List<InventoryDelta> {
        val deltas = ArrayList<InventoryDelta>(event.holders.size)
        for (i in event.holders.indices) {
            val holderId = interning.canonical(unit, event.holders[i])
            val itemKeyId = interning.canonical(unit, event.itemKeys[i])
            if (holderId == 0 || itemKeyId == 0) continue
            deltas += InventoryDelta(
                interning.resolveHolder(unit, holderId),
                interning.resolveItemKey(unit, itemKeyId),
                event.amounts[i],
            )
        }
        return deltas
    }

    private suspend fun causedBy(event: RingEvent): HolderId? {
        if (event.causedBy == 0) return null
        return storage.read {
            val id = interning.canonical(this, event.causedBy)
            if (id == 0) null else interning.resolveHolder(this, id)
        }
    }

    companion {
        private const val DEFAULT_MAX_BATCH = 1024
        private const val DEFAULT_IDLE_MILLIS = 2L
        private const val DEFAULT_FLUSH_MILLIS = 2_000L
        private const val STOPPED_RETRY_MILLIS = 1_000L
    }
}
