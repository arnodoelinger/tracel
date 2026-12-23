package com.tracel.storage.lsm

import com.tracel.annotations.Locked
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.common.io.closeQuietly
import com.tracel.platform.common.io.reason
import com.tracel.storage.StorageChore
import com.tracel.storage.lsm.io.Disk
import com.tracel.storage.lsm.io.LocalDisk
import com.tracel.storage.lsm.memtable.MemTable
import com.tracel.storage.lsm.table.*
import com.tracel.storage.lsm.version.*
import com.tracel.storage.lsm.wal.WalSegmentSet
import com.tracel.storage.lsm.wal.WalSyncPolicy
import com.tracel.storage.lsm.wal.replayWals
import com.tracel.storage.spi.*
import it.unimi.dsi.fastutil.longs.LongArrayList
import java.io.SyncFailedException
import java.lang.foreign.MemorySegment
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import java.util.logging.Level
import java.util.logging.Logger
import kotlin.concurrent.withLock

/**
 * The hand-rolled candidate: a log-structured store in `Kotlin` and `FFM`, with no native code
 * of ours and none of anyone else's.
 *
 * A write goes to a write-ahead log and an off-heap skip list. When the skip list fills it is
 * frozen and a maintenance thread writes it out as an immutable, `mmap`ed sorted segment; when
 * segments pile up at a level they are merged down into one.
 *
 * A read merges the live skip lists and every segment, resolving each key to its newest version
 * at or below the reader's snapshot. Publishing a flush or a compaction is one atomic manifest
 * rename, which is what makes a crash at any instant recover to a consistent prefix.
 *
 * This class is the lock and the [version] field, and almost nothing else. Every state change has
 * the same shape — compute outside the lock, then take it and [install] the result: swap the version,
 * retire what the swap replaced, publish the manifest — and that last half is the part a crash has
 * to survive. A rotation is the one swap that retires nothing, and it only writes the manifest.
 *
 * Threads: one writer calls [write]; readers take [snapshot]s without the lock; a flush thread,
 * a compaction thread and a sync thread do the rest, and none of them holds the lock while it
 * writes a segment.
 *
 * @see VersionSnapshot
 * @see SegmentFileFormat
 * @see SegmentRetirement
 * @see LsmSnapshot
 * @see planCompaction
 * @see replayWals
 */
class LsmEngine(
    private val directory: Path,
    internal val config: LsmOptions = LsmOptions(),
    private val disk: Disk = LocalDisk,
) : KeyValueEngine {
    override val name: String = "lsm"

    private val logger = Logger.getLogger(LsmEngine::class.java.name)

    internal val lock = ReentrantLock()
    private val flushed = lock.newCondition()

    private val flusher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Tracel-Storage-Flush").apply { isDaemon = true }
    }
    private val compactor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "Tracel-Storage-Compaction").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }
    private val syncer = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "Tracel-Storage-Sync").apply { isDaemon = true }
    }

    private val sequence = AtomicLong(0)
    private val generation = AtomicLong(0)
    private val writeCount = AtomicLong(0)
    private val flushCount = AtomicLong(0)
    private val compactionCount = AtomicLong(0)

    private val blocks = BlockCache()
    private val segmentWriter = SegmentMergeWriter(directory, disk, blocks, config)
    private val retirement = SegmentRetirement(disk)

    private val open = ArrayList<SegmentFileReader>()

    private val writing = ConcurrentHashMap.newKeySet<Long>()

    private var nextFileId: Long = 1
    private var logs: WalSegmentSet

    @Volatile
    private var failure: WritesStopped? = null

    private var healable = true

    @Volatile
    private var flushFailure: Throwable? = null

    private val healQueued = AtomicBoolean(false)
    private var healDelay = config.retryMillis

    @Volatile
    private var closed = false

    @Volatile
    private var version: VersionSnapshot

    private var published = -1L

    internal var syncFault: (() -> Unit)? = null
    internal var flushFault: (() -> Unit)? = null

    override val stopped: WritesStopped? get() = failure

    // region Startup and recovery

    init {
        disk.createDirectories(directory)
        disk.createDirectories(Manifest.segmentsDirectory(directory))
        Manifest.requireNotLost(directory, disk)
        val manifest = Manifest.read(directory, disk, config.vault)
        Manifest.sweep(directory, disk, manifest)

        val onDisk = manifest.segments.map(::openOrMend)
        val recovered = replayWals(directory, disk, manifest, config, segmentWriter)
        recovered.damaged?.let { [path, damage] ->
            logger.severe(
                "Write-ahead log ${path.fileName} is damaged ${damage.at} bytes into ${damage.size} and intact " +
                        "frames follow, so more went wrong than a write cut short. Started from everything before " +
                        "the damage; the ${damage.size - damage.at} bytes after it are dropped."
            )
        }

        open += onDisk
        open += recovered.sealed
        sequence.set(recovered.lastSequence)
        nextFileId = recovered.nextFileId

        recovered.active.walId = nextFileId++
        logs = WalSegmentSet(directory, disk, config.sync, recovered.active.walId, config.vault) { syncFault?.invoke() }
        version = VersionSnapshot(
            recovered.active,
            emptyList(),
            onDisk + recovered.sealed,
            recovered.lastSequence,
            recovered.lastSequence,
            generation.get(),
        )
        publish()
        // Replay can leave more level-0 segments than the fanout allows. Nothing has been written
        // since, so nothing else will notice until it does.
        if (recovered.sealed.isNotEmpty()) compactor.execute { compactWhileNeeded() }
        if (onDisk.any(::isOutdated)) compactor.execute { resealAll() }
        syncer.scheduleWithFixedDelay(::verifySoon, VERIFY_AFTER_MINUTES, VERIFY_EVERY_MINUTES, TimeUnit.MINUTES)
        // An interval policy only synced inside a later write: one write and then silence stayed unsynced
        (config.sync as? WalSyncPolicy.Interval)?.let { policy ->
            syncer.scheduleWithFixedDelay(
                {
                    if (!closed && failure == null) try {
                        sync()
                    } catch (_: Throwable) {
                    }
                },
                policy.millis,
                policy.millis,
                TimeUnit.MILLISECONDS
            )
        }
    }

    // endregion

    // region The writer's door

    override fun write(batch: MutationBatch, durable: Boolean) {
        if (batch.isEmpty()) return

        lock.withLock {
            check(!closed) { "Storage engine is closed." }
            failure?.let { throw WritesStopped(it.since, it.cause ?: it, it.fatal) }
            if (!fits(version.active, batch)) stopOnFailure { rotate(batch) }
            check(fits(version.active, batch)) {
                "A ${needs(batch)}-byte batch does not fit a freshly rotated " +
                        "${version.active.capacity}-byte memtable; the size accounting is wrong."
            }

            val seq = sequence.incrementAndGet()
            stopOnFailure { logs.append(seq, batch) }

            // fits() above already reserved room for this exact batch under the same lock, so
            // put() failing here would mean two batches raced into one memtable without a
            // rotation between them. The check() is there to turn that bug into a loud crash
            // instead of a silently truncated write.
            val table = version.active
            batch.forEach { key, value ->
                check(table.put(key, value, seq)) {
                    "Memtable overflowed mid-batch (${table.bytesUsed} of ${table.capacity} bytes used, the batch " +
                            "needs ${needs(batch)} for ${batch.size} entries); the fit check above exists so this " +
                            "cannot happen."
                }
            }
            version.lastSequence = seq
            writeCount.incrementAndGet()

            // The batch is in the memtable and readers see it, so from here on a failure stops the writes after it,
            // not this one. Throwing would make the caller redo a batch that is already applied. The drainer, for
            // one, would book the same events twice. It goes to disk with the rest when the engine heals.
            if (durable) stopAfterCommit { logs.syncPerPolicy() }

            // A batch too big for an ordinary memtable got one sized for it. Send that one on its
            // way now rather than letting the server run on an oversized table for however long it
            // takes to fill — the write-ahead log tracks the table, and a table that does not
            // rotate is a log that does not get retired.
            if (table.capacity > config.memtableBytes) stopAfterCommit { rotate(null) }
        }
    }

    override fun snapshot(): EngineSnapshot {
        while (true) {
            val pinned = version
            val at = pinned.lastSequence
            retirement.pin(pinned.generation, at)
            if (version === pinned) return LsmSnapshot(this, pinned, at, pinned.generation)
            retirement.release(pinned.generation, at)
        }
    }

    internal fun releaseSnapshot(generation: Long, at: Long) {
        retirement.release(generation, at)
        if (lock.tryLock()) {
            try {
                retirement.sweep(published)
            } finally {
                lock.unlock()
            }
        }
    }

    override fun sync(): Unit = syncLogs()

    @Locked
    internal fun syncLogsLocked() {
        failure?.let { throw WritesStopped(it.since, it.cause ?: it, it.fatal) }
        stopOnFailure { logs.sync() }
    }

    override fun stats(): EngineStats {
        val current = version
        return EngineStats(
            syncs = logs.syncs,
            liveBytes = current.segments.sumOf { it.meta.fileBytes },
            segmentCount = current.segments.size,
            memtableBytes = current.active.bytesUsed + current.frozen.sumOf { it.bytesUsed },
            walBytes = logs.bytes,
            writes = writeCount.get(),
            flushes = flushCount.get(),
            compactions = compactionCount.get(),
        )
    }

    // endregion

    // region Lifecycle

    override fun compactEverything() {
        flushNow()
        compactor.submit {
            compactWhileNeeded()
            val categories = version.segments.filter { it.meta.isHistory }.map { it.meta.category }
            for (category in categories.toSortedSet()) if (!clear(category)) return@submit
        }.get()
        quiesce()
    }

    override fun flush() = flushNow()

    override fun history(category: Int): List<HistorySegment> =
        version.segments.filter { it.meta.category == category }.map { reader ->
            (val id, val entries, val fileBytes, val category1 = category, val window) = reader.meta
            val start = window * config.windowMillis
            HistorySegment(
                id, category1, window, start, start + config.windowMillis,
                entries.toLong(), fileBytes,
            )
        }.sortedWith(compareBy({ it.window }, { it.id }))

    override fun dropHistory(category: Int, endedBefore: Long): Dropped {
        require(category != SegmentClassifier.STATE) { "State is not history, and is never dropped." }
        return compactor.submit<Dropped> { dropNow(category, endedBefore) }.get()
    }

    override fun <T> readSegment(id: Long, prefix: ByteArray, read: (EngineCursor) -> T): T? {
        val snapshot = snapshot() as LsmSnapshot
        snapshot.use { snapshot ->
            return snapshot.scanSegment(id, prefix)?.use(read)
        }
    }

    override fun editSegment(id: Long, edit: (ByteArray, MemorySegment?) -> SegmentEdit): Rewritten =
        compactor.submit<Rewritten> { rewriteNow(id, edit) }.get()

    /**
     * Set by tests to stop a wipe after its log is on disk and before the manifest that makes it count.
     */
    internal var wipeHook: (() -> Unit)? = null

    override fun wipe(keep: MutationBatch?) {
        quiesce()
        lock.withLock {
            val previous = version.lastSequence
            val fresh = MemTable(maxOf(config.memtableBytes, keep?.let { needs(it) * 2 } ?: 0L))
            fresh.walId = nextFileId++
            try {
                logs.restartAt(fresh.walId)
                var last = previous
                if (keep != null && !keep.isEmpty()) {
                    val seq = sequence.incrementAndGet()
                    logs.append(seq, keep)
                    keep.forEach { key, value ->
                        check(
                            fresh.put(
                                key,
                                value,
                                seq
                            )
                        ) { "The memtable made for a wipe cannot hold what the wipe keeps." }
                    }
                    logs.sync()
                    last = seq
                }
                wipeHook?.invoke()

                val discarded = version
                install(
                    VersionSnapshot(fresh, emptyList(), emptyList(), last, previous, generation.incrementAndGet()),
                    segments = discarded.segments,
                    tables = buildList {
                        add(discarded.active)
                        addAll(discarded.frozen)
                    },
                )
            } catch (e: Throwable) {
                stop(e, healable = false)
                throw e
            }
        }
        quiesce()
    }

    /**
     * Waits out every pending flush and compaction. Tests and shutdown.
     */
    fun quiesce() {
        flusher.submit { }.get()
        compactor.submit { }.get()
    }

    /**
     * Flushes the active memtable and waits for it. Tests and shutdown.
     */
    fun flushNow() {
        lock.withLock { if (failure == null && version.active.entries > 0) stopOnFailure { rotate(null) } }
        quiesce()
        quiesce()
    }

    override fun close() = shutdown(seal = true)

    internal fun halt() = shutdown(seal = false)

    private fun shutdown(seal: Boolean) {
        // Three sections, and the maintenance threads have to stop between the first two: sealing
        // while a flush is still running would publish two versions of the same table.
        lock.withLock {
            if (closed) return
            closed = true
            try {
                logs.close()
            } catch (e: Throwable) {
                logger.log(
                    Level.WARNING,
                    "Write-ahead log failed to sync on shutdown (${e.reason()}). Sealing still saves what is in memory.",
                    e
                )
            }
        }
        syncer.shutdownNow()
        flusher.shutdown()
        flusher.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)
        compactor.shutdown()
        compactor.awaitTermination(SHUTDOWN_WAIT_SECONDS, TimeUnit.SECONDS)
        lock.withLock {
            if (seal) try {
                sealOnShutdown()
            } catch (e: Throwable) {
                val what =
                    if (logs.broken) "It is lost, the write-ahead log is broken too." else "It is replayed from the write-ahead log on the next start."
                logger.log(Level.SEVERE, "Could not save what was in memory on shutdown (${e.reason()}). $what", e)
            }
            open.forEach { it.closeQuietly() }
            retirement.closeAll()
            version.closeMemTables()
        }
    }

    private fun sealOnShutdown() {
        val pending = buildList {
            if (version.active.entries > 0) add(version.active)
            addAll(version.frozen.filter { it.entries > 0 })
        }
        if (pending.isEmpty()) {
            if (logs.ids.isEmpty()) return
            logs.clear()
            publish()
            return
        }
        // Oldest first: a later segment has to carry the higher ID so it shadows the earlier one
        val written = pending.sortedBy { it.minSequence }
            .flatMap { segmentWriter.seal(it, { nextFileId++ }, horizon = Long.MAX_VALUE) }
        open += written
        logs.clear()
        install(
            VersionSnapshot(
                version.active,
                version.frozen,
                version.segments + written,
                version.lastSequence,
                version.lastSequence,
                generation.incrementAndGet(),
            ),
        )
    }

    // endregion

    // region The write path, all under lock

    private fun fits(table: MemTable, batch: MutationBatch): Boolean =
        table.bytesUsed + needs(batch) <= table.capacity

    private fun needs(batch: MutationBatch): Long = batch.byteSize() + batch.size * MemTable.MAX_ENTRY_OVERHEAD

    private fun rotate(oversized: MutationBatch?) {
        var waited = 0L
        while (version.frozen.size >= config.maxFrozenMemtables) {
            check(!closed) { "Storage engine is closed." }
            flushFailure?.let { throw stop(it, healable = true) }
            flushed.await(FLUSH_POLL_MILLIS.toLong(), TimeUnit.MILLISECONDS)
            waited += FLUSH_POLL_MILLIS
            if (waited == FLUSH_WAIT_MILLIS) {
                logger.warning("Flushes are behind: ${version.frozen.size} memtables wait for the disk. Writes are slowed down.")
            }
        }

        val needed = oversized?.let(::needs) ?: 0L
        val frozen = version.active
        val fresh = MemTable(maxOf(config.memtableBytes, needed * 2))
        fresh.walId = nextFileId++
        logs.rollTo(fresh.walId)

        version = version.freezing(frozen, fresh, generation.incrementAndGet())
        writeManifest()
        flusher.execute { flushOldest() }
    }

    // endregion

    // region The maintenance threads

    private fun flushOldest() {
        val frozen = lock.withLock { if (closed) null else version.frozen.firstOrNull() } ?: return
        try {
            flushFault?.invoke()
            val ids = LongArrayList()
            try {
                val readers =
                    segmentWriter.seal(frozen, { reserveSegmentId().also { ids.add(it) } }, retirement.horizon())

                lock.withLock {
                    if (closed) {
                        readers.forEach { it.closeQuietly() }
                        return
                    }
                    open += readers
                    logs.forget(frozen.walId)
                    writing.removeAll(ids)
                    install(version.flushed(frozen, readers, generation.incrementAndGet()), tables = listOf(frozen))
                    flushed.signalAll()
                }
                if (flushFailure != null) {
                    flushFailure = null
                    logger.info("Flushes work again.")
                }
            } finally {
                writing.removeAll(ids)
            }
            flushCount.incrementAndGet()
            runCatching { compactor.execute { compactWhileNeeded() } }.orLog(StorageChore.COMPACTION)
        } catch (e: Throwable) {
            // The write-ahead log still holds every one of these writes, so a failed flush costs
            // memory and a longer recovery, not data, as long as it is tried again rather than dropped.
            if (flushFailure == null) {
                logger.log(
                    Level.SEVERE,
                    "Flush failed (${e.reason()}). Data is safe in the write-ahead log. Retrying.",
                    e
                )
            } else {
                logger.failed("Flush failed again", e, level = Level.FINE)
            }
            flushFailure = e
            if (!closed) {
                runCatching {
                    flusher.execute {
                        Thread.sleep(config.retryMillis)
                        if (!closed) flushOldest()
                    }
                }.orLog(StorageChore.FLUSH)
            }
        }
    }

    private fun compactWhileNeeded() {
        if (!mergeWhileNeeded()) return
        for (category in uncleared(version, config.windowOf(config.clock()))) if (!clear(category)) return
    }

    private fun mergeWhileNeeded(): Boolean {
        while (true) {
            val plan = lock.withLock {
                if (closed) return false
                planCompaction(version, config, config.windowOf(config.clock())) ?: return true
            }
            if (!compact(plan)) return false
        }
    }

    private fun clear(category: Int): Boolean {
        try {
            val openWindow = config.windowOf(config.clock())
            val segments = version.segments.filter { it.meta.category == category }
            val dead = findDead(segments, retirement.horizon()) { closed }
                .filter { it.segment.meta.window < openWindow }
                .sortedBy { it.segment.meta.window }
            for (one in dead) {
                val latest = one === dead.last() && one.segment.meta.level != CLEARED
                if (!latest && !one.worthIt()) continue
                if (!mergeWhileNeeded()) return false
                rewrite(one)
            }
            return true
        } catch (e: Throwable) {
            logger.log(Level.SEVERE, "Clearing old days failed (${e.reason()}). Retrying later.", e)
            return false
        }
    }

    private fun isOutdated(segment: SegmentFileReader): Boolean = segment.sealed != (config.vault?.writes == true)

    private fun resealAll() {
        val total = version.segments.count(::isOutdated)
        val what = if (config.vault?.writes == true) "Encrypting" else "Decrypting"
        logger.info("$what the history written before: $total files, in the background.")
        try {
            while (!closed) {
                val old = version.segments.firstOrNull(::isOutdated) ?: break
                val [done] = replace(old, old.meta.entries) { id -> writeAgain(old, id) }
                if (!done || !mergeWhileNeeded()) return
            }
            if (!closed) logger.info("$what is done.")
        } catch (e: Throwable) {
            logger.log(Level.SEVERE, "$what stopped (${e.reason()}). It goes on after the next start.", e)
        }
    }

    private fun rewrite(dead: DeadRows) {
        val old = dead.segment
        if (lock.withLock { closed || version.segments.none { it === old } }) return
        val kept = old.meta.entries - dead.rows.cardinality()
        replace(old, kept) { id ->
            segmentWriter.write(
                runs = arrayOf(LiveRun(old, dead.rows)),
                id = id,
                level = CLEARED,
                expectedEntries = kept,
                horizon = retirement.horizon(),
                category = old.meta.category,
                window = old.meta.window,
            )
        }
    }

    private fun compact(plan: CompactionPlan): Boolean {
        try {
            val id = reserveSegmentId()
            val reader = try {
                segmentWriter.write(
                    runs = Array(plan.inputs.size) { SegmentRun(plan.inputs[it]) },
                    id = id,
                    level = plan.level + 1,
                    expectedEntries = plan.expectedEntries,
                    horizon = retirement.horizon(),
                    dropTombstones = plan.dropTombstones,
                    category = plan.category,
                    window = plan.window,
                )
            } catch (e: Throwable) {
                writing -= id
                throw e
            }

            lock.withLock {
                if (closed) {
                    writing -= id
                    reader.closeQuietly()
                    return false
                }
                open += reader
                open.removeAll(plan.inputs.toSet())
                writing -= id
                install(
                    version.compacted(plan.inputs, listOf(reader), generation.incrementAndGet()),
                    segments = plan.inputs
                )
            }
            compactionCount.incrementAndGet()
            return true
        } catch (e: Throwable) {
            // Nothing was published, so the previous manifest is still in force and the inputs are
            // all still live. The orphaned output gets swept on the next publish or restart.
            logger.log(Level.SEVERE, "Compaction failed (${e.reason()}). Nothing changed on disk. Retrying later.", e)
            if (!closed) plan.inputs.forEach(::mendIfBad)
            return false
        }
    }

    // endregion

    // region Bad files

    /**
     * Verify all files.
     */
    internal fun verifyNow() {
        verifySoon()
        quiesce()
    }

    private fun openOrMend(meta: SegmentMetadata): SegmentFileReader {
        val path = Manifest.segmentPath(directory, meta.id)
        return try {
            SegmentFileFormat.open(path, meta, blocks, disk, config.vault)
        } catch (e: Exception) {
            if (!runCatching { disk.mend(path) }.getOrDefault(false)) throw e
            SegmentFileFormat.open(path, meta, blocks, disk, config.vault).also {
                logger.warning("${path.fileName} was missing or damaged (${e.reason()}). It is back from the copy.")
            }
        }
    }

    private fun verifySoon() {
        for (segment in version.segments) try {
            compactor.execute { if (!closed && version.segments.any { it === segment }) mendIfBad(segment) }
        } catch (_: RejectedExecutionException) {
            return
        }
    }

    private fun mendIfBad(old: SegmentFileReader) {
        val name = old.path.fileName
        try {
            val at = old.firstBadBlock { !closed }
            if (at < 0) return
            val spare = old.path.resolveSibling("$name.mend")
            try {
                if (!disk.mend(old.path, spare)) {
                    logger.severe("$name is damaged at byte $at: the disk is failing, or something wrote over it. " +
                            "What is in that part of the history cannot be read, and there is no copy to take it from.")
                    return
                }
                SegmentFileFormat.open(spare, old.meta, BlockCache(), disk, config.vault).use { good ->
                    check(good.firstBadBlock { !closed } < 0) { "The copy is damaged too." }
                    val [done] = replace(old, old.meta.entries) { id -> writeAgain(good, id) }
                    if (done) logger.warning("$name was damaged at byte $at. It is back from the copy, nothing is lost. Check the disk.")
                }
            } finally {
                disk.delete(spare)
            }
        } catch (e: Throwable) {
            logger.log(Level.SEVERE, "$name is damaged and could not be brought back (${e.reason()}).", e)
        }
    }

    private fun writeAgain(from: SegmentFileReader, id: Long): SegmentFileReader = segmentWriter.write(
        runs = arrayOf(SegmentRun(from)),
        id = id,
        level = from.meta.level,
        expectedEntries = from.meta.entries,
        horizon = retirement.horizon(),
        category = from.meta.category,
        window = from.meta.window,
    )

    @Locked
    internal fun reserveSegmentIdLocked(): Long = nextFileId++.also { writing += it }

    // endregion

    // region Stopping and healing

    private inline fun <T> stopOnFailure(work: () -> T): T = try {
        work()
    } catch (e: WritesStopped) {
        throw e
    } catch (e: Throwable) {
        throw stop(e, healable = true)
    }

    private inline fun stopAfterCommit(work: () -> Unit) {
        try {
            work()
        } catch (_: WritesStopped) {
        } catch (e: Throwable) {
            stop(e, healable = true)
        }
    }

    @Locked
    internal fun stopLocked(cause: Throwable, healable: Boolean): WritesStopped {
        failure?.let { return it }
        if (closed) return WritesStopped(System.currentTimeMillis(), cause)
        val stopped = WritesStopped(System.currentTimeMillis(), cause, fatal = !healable || cause.isHopeless())
        failure = stopped
        this.healable = healable
        val after = if (healable) "New history is kept in memory. Retrying." else "Nothing is written until a restart."
        logger.log(Level.SEVERE, "Storage stopped writing (${cause.reason()}). $after", cause)
        if (healable) scheduleHeal()
        return stopped
    }

    private fun Throwable.isHopeless(): Boolean = generateSequence(this) { it.cause }.any {
        it is SyncFailedException || it.message?.contains("Read-only file system") == true
    }

    private fun scheduleHeal() {
        if (!healQueued.compareAndSet(false, true)) return
        try {
            syncer.schedule({
                try {
                    flusher.execute { heal() }
                } catch (_: RejectedExecutionException) {
                    healQueued.set(false)
                }
            }, healDelay, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            healQueued.set(false)
        }
    }

    private fun heal() {
        healQueued.set(false)
        val since = failure ?: return
        if (closed || !healable) return
        val ids = LongArrayList()
        try {
            flushFault?.invoke()
            val tables = version.let { current -> current.frozen + current.active }
            val written = tables.filter { it.entries > 0 }.sortedBy { it.minSequence }
                .flatMap { segmentWriter.seal(it, { reserveSegmentId().also(ids::add) }, retirement.horizon()) }

            lock.withLock {
                if (closed) {
                    written.forEach { it.closeQuietly() }
                    return
                }
                val current = version
                check(current.active === tables.last() && current.frozen == tables.dropLast(1)) {
                    "The memtables changed while writes were stopped."
                }
                val fresh = MemTable(config.memtableBytes)
                fresh.walId = nextFileId++
                logs.replaceAll(fresh.walId)
                open += written
                val last = current.lastSequence
                install(
                    VersionSnapshot(
                        fresh,
                        emptyList(),
                        current.segments + written,
                        last,
                        last,
                        generation.incrementAndGet()
                    ),
                    tables = tables,
                )
                failure = null
                flushFailure = null
                healDelay = config.retryMillis
                flushed.signalAll()
            }
            val seconds = (System.currentTimeMillis() - since.since) / 1000
            logger.info("Storage is writing again after $seconds s.")
        } catch (e: Throwable) {
            logger.log(Level.FINE, "Storage still cannot write (${e.reason()}). Retrying in $healDelay ms.", e)
            healDelay = (healDelay * 2).coerceAtMost(HEAL_MAX_MILLIS)
            scheduleHeal()
        } finally {
            writing.removeAll(ids)
        }
    }

    private fun install(
        next: VersionSnapshot,
        segments: Collection<SegmentFileReader> = emptyList(),
        tables: Collection<MemTable> = emptyList(),
    ) {
        version = next
        for (segment in segments) retirement.retire(segment, next.generation)
        for (table in tables) retirement.retire(table, next.generation)
        publish()
    }

    private fun publish() {
        val manifest = writeManifest()
        retirement.sweep(published)
        runCatching { Manifest.sweep(directory, disk, manifest, writing) }.orLog(StorageChore.SWEEP)
    }

    private fun writeManifest(): Manifest {
        val current = version
        val manifest = Manifest(
            lastSequence = current.durableSequence,
            nextFileId = nextFileId,
            walIds = logs.ids,
            segments = current.segments.map { it.meta },
        )
        manifest.write(directory, disk, config.vault)
        published = current.generation
        return manifest
    }

    @Locked
    internal fun dropNowLocked(category: Int, endedBefore: Long): Dropped {
        if (closed) return Dropped(0, 0, 0)
        val doomed = version.segments.filter {
            it.meta.category == category && (it.meta.window + 1) * config.windowMillis <= endedBefore
        }
        if (doomed.isEmpty()) return Dropped(0, 0, 0)
        open.removeAll(doomed.toSet())
        install(version.compacted(doomed, emptyList(), generation.incrementAndGet()), segments = doomed)
        return Dropped(doomed.size, doomed.sumOf { it.meta.entries.toLong() }, doomed.sumOf { it.meta.fileBytes })
    }

    private fun rewriteNow(id: Long, edit: (ByteArray, MemorySegment?) -> SegmentEdit): Rewritten {
        val old = lock.withLock { if (closed) null else version.segments.firstOrNull { it.meta.id == id } }
            ?: return Rewritten(0, 0)

        var kept = 0
        var removed = 0L
        var replaced = 0
        val census = SegmentRun(old)
        census.seek(EMPTY_KEY)
        while (census.valid) {
            when (edit(census.userKeyBytes(), census.value())) {
                SegmentEdit.Drop -> removed++
                SegmentEdit.Keep -> kept++
                is SegmentEdit.Replace -> {
                    kept++
                    replaced++
                }
            }
            census.next()
        }
        if (removed == 0L && replaced == 0) return Rewritten(0, 0)

        var current: SegmentEdit = SegmentEdit.Keep
        val [done, replacement] = replace(old, kept) { newId ->
            segmentWriter.write(
                arrayOf(SegmentRun(old)), newId, old.meta.level, kept, retirement.horizon(),
                category = old.meta.category, window = old.meta.window,
                accept = { run ->
                    current = edit(run.userKeyBytes(), run.value())
                    current != SegmentEdit.Drop
                },
                replace = { _ -> (current as? SegmentEdit.Replace)?.value },
            )
        }
        if (!done) return Rewritten(0, 0)
        return Rewritten(removed, old.meta.fileBytes - (replacement?.meta?.fileBytes ?: 0))
    }

    private fun replace(
        old: SegmentFileReader,
        kept: Int,
        write: (id: Long) -> SegmentFileReader,
    ): Pair<Boolean, SegmentFileReader?> {
        val replacement = if (kept == 0) null else {
            val id = reserveSegmentId()
            try {
                write(id)
            } catch (e: Throwable) {
                writing -= id
                throw e
            }
        }
        lock.withLock {
            replacement?.let { writing -= it.meta.id }
            if (closed) {
                replacement?.closeQuietly()
                return false to null
            }
            replacement?.let { open += it }
            open.remove(old)
            install(
                version.compacted(listOf(old), listOfNotNull(replacement), generation.incrementAndGet()),
                segments = listOf(old)
            )
        }
        return true to replacement
    }

    // endregion

    companion {
        private val EMPTY_KEY = ByteArray(0)

        private const val FLUSH_WAIT_MILLIS = 2000L
        private const val HEAL_MAX_MILLIS = 30_000L
        private const val FLUSH_POLL_MILLIS = 25
        private const val VERIFY_AFTER_MINUTES = 15L
        private const val VERIFY_EVERY_MINUTES = 24L * 60
        private const val SHUTDOWN_WAIT_SECONDS = 30L
    }
}
