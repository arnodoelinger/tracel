package com.tracel.storage.admin

import com.tracel.annotations.Locked
import com.tracel.engine.model.log.Seq
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackJobId
import com.tracel.engine.model.transaction.TxnId
import com.tracel.engine.store.Counters
import com.tracel.storage.StorageUnit
import com.tracel.storage.TracelStorage
import com.tracel.storage.codec.Scalar
import com.tracel.storage.codec.Tag
import com.tracel.storage.spi.MutationBatch
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Durable ID allocation, a block at a time.
 */
class StoredCounters(private val storage: TracelStorage, private val blockSize: Long = DEFAULT_BLOCK_SIZE) : Counters {
    private class Reservation(var next: Long, var exhaustedAt: Long)

    internal val lock = ReentrantLock()
    private val reserved = HashMap<Int, Reservation>()

    private val issued = AtomicLong()

    override val seqIssued: Long get() = issued.get()

    init {
        storage.afterReplace(this::forget)
    }

    /**
     * @return a new transaction ID.
     */
    override suspend fun nextTxnId(): TxnId = TxnId(next(TXN))

    /**
     * @return a new sequence number.
     */
    override suspend fun nextSeq(): Seq = nextSeqRange(1)

    /**
     * @return the first of [count] consecutive new sequence numbers.
     */
    override suspend fun nextSeqRange(count: Int): Seq {
        require(count > 0) { "A range of $count sequences is not a range." }
        return Seq(next(SEQ, count)).also { issued.addAndGet(count.toLong()) }
    }

    /**
     * @return a new lot ID.
     */
    suspend fun nextLotId(): LotId = LotId(next(LOT))

    /**
     * @return a new rollback job ID.
     */
    override suspend fun nextRollbackJobId(): RollbackJobId = RollbackJobId(next(ROLLBACK_JOB))

    suspend fun nextPendingDeliveryId(): Long = next(PENDING_DELIVERY)

    /**
     * @return a new lot ID.
     */
    fun nextLotIdOn(unit: StorageUnit): LotId = LotId(nextOn(unit, LOT))

    /**
     * @return a new FIFO sequence number, inside [unit].
     */
    fun nextFifoSeqOn(unit: StorageUnit): Long = nextOn(unit, PLACEMENT)

    /**
     * @return a new pack ID, inside [unit].
     */
    fun nextPackIdOn(unit: StorageUnit): Long = nextOn(unit, PACK)

    /**
     * @return the transaction ID the next [nextTxnId] would hand out, without taking it.
     */
    override suspend fun peekTxnId(): Long {
        lock.lock()
        val cached = try {
            reserved[TXN]?.takeIf { it.next < it.exhaustedAt }?.next
        } finally {
            lock.unlock()
        }
        if (cached != null) return cached
        return storage.read {
            get(Tag.COUNTER[TXN])?.let(Scalar::asLong) ?: 1L
        }
    }

    /**
     * Drops the blocks held in memory: the store they were reserved from was replaced.
     */
    @Locked
    internal fun forgetLocked() {
        reserved.clear()
    }

    private suspend fun next(name: Int, count: Int = 1): Long {
        val size = blockSize + count - 1
        while (true) {
            lock.withLock {
                val held = reserved[name]
                if (held != null && held.next + count <= held.exhaustedAt) {
                    return held.next.also { held.next += count }
                }
            }
            val start = reserve(name, size)
            lock.withLock {
                val held = reserved[name]
                if (held == null || held.next <= start) reserved[name] = Reservation(start, start + size)
            }
        }
    }

    @Locked
    internal fun nextOnLocked(unit: StorageUnit, name: Int): Long {
        val reservation = reserved[name]
        if (reservation != null && reservation.next < reservation.exhaustedAt) return reservation.next++
        val key = Tag.COUNTER[name]
        val start = unit.get(key)?.let(Scalar::asLong) ?: first(name)
        unit.putPinned(key, Scalar.long(start + blockSize))
        keepSpent(unit, key, start + blockSize)
        reserved[name] = Reservation(start + 1, start + blockSize)
        return start
    }

    private suspend fun reserve(name: Int, size: Long): Long = storage.write {
        val key = Tag.COUNTER[name]
        val value = get(key)?.let(Scalar::asLong) ?: first(name)
        putPinned(key, Scalar.long(value + size))
        keepSpent(this, key, value + size)
        value
    }

    private fun keepSpent(unit: StorageUnit, key: ByteArray, until: Long) {
        unit.afterAbort {
            val durable = storage.engine.snapshot().use { it.get(key)?.let(Scalar::asLong) } ?: 0L
            if (durable < until) storage.engine.write(
                MutationBatch().apply { put(key, Scalar.long(until)) },
                durable = true
            )
        }
    }

    companion {
        const val LOT = 1
        const val PLACEMENT = 2
        const val TXN = 3
        const val SEQ = 4
        const val ROLLBACK_JOB = 5
        const val PENDING_DELIVERY = 6
        const val PACK = 7
        const val IMPORT_SEQ = 8
        const val DEFAULT_BLOCK_SIZE = 256L
        const val SEQ_BASE = 1L shl 40

        fun first(name: Int): Long = if (name == SEQ) SEQ_BASE else 1L
    }
}
