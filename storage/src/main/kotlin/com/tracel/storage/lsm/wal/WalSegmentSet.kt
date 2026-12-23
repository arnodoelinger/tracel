package com.tracel.storage.lsm.wal

import com.tracel.storage.lsm.io.Disk
import com.tracel.storage.lsm.seal.Vault
import com.tracel.storage.lsm.version.Manifest
import com.tracel.storage.spi.MutationBatch
import it.unimi.dsi.fastutil.longs.LongArrayList
import java.nio.file.Path

/**
 * Keeps the current write-ahead log and a list of the older ones that are still in memory.
 *
 * The engine's [Manifest] keeps the same list on disk, so a restart can replay them to recover the last state.
 *
 * @see WriteAheadLog
 * @see Manifest
 */
internal class WalSegmentSet(
    private val directory: Path,
    private val disk: Disk,
    private val policy: WalSyncPolicy,
    firstId: Long,
    private val vault: Vault? = null,
    private val beforeSync: () -> Unit = { },
) {
    private var current: WriteAheadLog = open(firstId)
    private var live = LongArrayList().apply { add(firstId) }
    private var closedSyncs = 0L
    private var lastSyncMillis = System.currentTimeMillis()

    val ids: List<Long> get() = LongArrayList(live)
    val bytes: Long get() = current.bytes
    val broken: Boolean get() = current.broken != null
    val syncs: Long get() = closedSyncs + current.syncs

    /**
     * Appends a batch to the current log, with its sequence.
     */
    fun append(sequence: Long, batch: MutationBatch) = current.append(sequence, batch)

    /**
     * Makes the last write durable, or does not, according to the configured policy.
     */
    fun sync() = current.sync()

    /**
     * Makes the last write durable, or does not, according to the configured policy.
     *
     * `Interval` is the only one with state: it is "at most one `fsync` per N milliseconds", so a
     * burst of writes pays for one and a quiet server still gets one soon after each.
     */
    fun syncPerPolicy() {
        when (policy) {
            WalSyncPolicy.EveryBatch -> current.sync()
            WalSyncPolicy.Never -> Unit
            is WalSyncPolicy.Interval -> {
                val now = System.currentTimeMillis()
                if (now - lastSyncMillis >= policy.millis) {
                    current.sync()
                    lastSyncMillis = now
                }
            }
        }
    }

    /**
     * Closes the current log and opens [id]. The older ones stay: their tables are still in memory.
     */
    fun rollTo(id: Long) {
        closeCurrent()
        live.add(id)
        current = open(id)
    }

    /**
     * The same, and drops every older log — for a wipe, where those tables are being thrown away.
     */
    fun restartAt(id: Long) {
        closeCurrent()
        live = LongArrayList().apply { add(id) }
        current = open(id)
    }

    /**
     * Opens [id] and drops every older log without syncing it:
     * what they held has been sealed into segments, so neither a broken log
     * nor a full disk gets a say anymore.
     *
     * The new log is opened first, and if that fails nothing has changed.
     */
    fun replaceAll(id: Long) {
        val fresh = open(id)
        closedSyncs += current.syncs
        current.abandon()
        live = LongArrayList().apply { add(id) }
        current = fresh
    }

    /**
     * This log's memtable is on disk now, so a restart no longer needs it.
     */
    fun forget(id: Long) {
        live.rem(id)
    }

    /**
     * Nothing is left in memory, so nothing needs replaying. Shutdown, after sealing.
     */
    fun clear() {
        live.clear()
    }

    /**
     * Closes the current log, and makes sure its last write is durable. A broken one is only closed.
     */
    fun close() = current.close()

    private fun closeCurrent() {
        current.sync()
        current.close()
        closedSyncs += current.syncs
    }

    private fun open(id: Long): WriteAheadLog = WriteAheadLog.create(
        path = Manifest.walPath(directory, id),
        disk = disk,
        seal = vault?.takeIf { it.writes }?.of(Vault.Kind.LOG, id),
        beforeSync = beforeSync,
    )
}
