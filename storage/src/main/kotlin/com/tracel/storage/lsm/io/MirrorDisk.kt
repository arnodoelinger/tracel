package com.tracel.storage.lsm.io

import com.tracel.platform.common.io.reason
import com.tracel.storage.lsm.seal.Vault
import com.tracel.storage.lsm.version.Manifest
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Level
import java.util.logging.Logger

/**
 * The database in [home], and behind it, on a thread of its own, the same database again in [copy].
 *
 * Whatever happens in [home] happens in [copy] in the same order: a file is there before the manifest that names it,
 * and goes after the manifest that no longer does. So the copy is a whole database at any moment, a little older
 * than the real one. Nobody ever waits for it, and if it breaks the server does not notice: it is brought up to date later.
 *
 * Nothing is copied before [start].
 */
class MirrorDisk(
    private val home: Path,
    private val copy: Path,
    private val vault: Vault?,
    private val primary: Disk = LocalDisk,
    private val replica: Disk = LocalDisk,
    private val retryMillis: Long = RETRY_MILLIS,
) : Disk by primary, AutoCloseable {
    private val logger = Logger.getLogger(MirrorDisk::class.java.name)
    private val worker = ScheduledThreadPoolExecutor(1) { runnable ->
        Thread(runnable, "Tracel-Storage-Mirror").apply {
            isDaemon = true
            priority = Thread.MIN_PRIORITY
        }
    }.apply { executeExistingDelayedTasksAfterShutdownPolicy = false }

    @Volatile
    private var following = false
    private val waiting = AtomicInteger()

    // Only the engine publishes, one at a time and under its lock
    private var renamed = false

    // How far each log has got at home, for the logs that wait for their turn
    private val grown = ConcurrentHashMap<Path, Long>()

    // The rest belongs to the worker
    // What the copy has under these names is not, or no longer, what the original has
    private val doomed = LinkedHashSet<Path>()
    private var behind = false

    /**
     * Whether the copy has everything the original does.
     */
    val upToDate: Boolean get() = following && waiting.get() == 0

    /**
     * Starts to follow. The first thing it does is copy what is missing, which may be everything.
     */
    fun start() = enqueue(0) { bringUpToDate() }

    /**
     * Brings the database back from the copy, if there is a copy and nothing at all at [home].
     *
     * @return whether it did.
     */
    fun restoreIfLost(): Boolean {
        val marker = home.resolve(RESTORING)
        if (primary.exists(home.resolve(Manifest.NAME)) || !replica.exists(copy.resolve(Manifest.NAME))) {
            primary.delete(marker)
            return false
        }
        // Files without a manifest are either what is left of a database, or of a restore that was cut short
        if (!primary.exists(marker)) Manifest.requireNotLost(home, primary)
        val manifest = Manifest.read(copy, replica, vault)
        primary.createDirectories(Manifest.segmentsDirectory(home))
        primary.write(marker, fresh = true).close()
        primary.syncDirectory(home)
        for (path in filesOf(home, manifest)) copyWhole(replica, mirrored(path), primary, path)
        primary.syncDirectory(Manifest.segmentsDirectory(home))
        publish(primary, home, replica.readAll(copy.resolve(Manifest.NAME)))
        primary.delete(marker)
        return true
    }

    /**
     * Throws if the copy must not be written over: it belongs to another database, or it is ahead of this one.
     */
    fun requireOurs() {
        if (!replica.exists(copy.resolve(Manifest.NAME)) || !primary.exists(home.resolve(Manifest.NAME))) return
        val theirs = try {
            Manifest.read(copy, replica, vault).lastSequence
        } catch (e: IllegalArgumentException) {
            logger.warning("The copy of the database is damaged and is made again. ${e.message}")
            return
        }
        val ours = Manifest.read(home, primary, vault).lastSequence
        check(theirs <= ours) {
            "The copy in $copy is newer than the database in $home. If the database was put back from an old backup and " +
                    "that is what you want, delete the copy. If not, delete the database, and it is brought back from the copy."
        }
    }

    override fun write(path: Path, fresh: Boolean): Disk.Sink {
        val sink = primary.write(path, fresh)
        val name = path.fileName.toString()
        return when {
            name.endsWith(Manifest.LOG_SUFFIX) -> {
                val size = primary.size(path)
                // Whatever the copy has under this name is not this log
                if (size == 0L) queue {
                    replica.write(mirrored(path), fresh = true).close()
                    doomed.remove(path)
                }
                LogSink(sink, path, size)
            }
            name.endsWith(Manifest.SEGMENT_SUFFIX) -> SegmentSink(sink, path)
            else -> sink
        }
    }

    override fun replace(from: Path, to: Path) {
        primary.replace(from, to)
        if (to.fileName.toString() == Manifest.NAME) renamed = true
    }

    // Until its name is on the disk for good, a power cut may bring the manifest before it back
    override fun syncDirectory(directory: Path) {
        primary.syncDirectory(directory)
        if (directory != home || !renamed) return
        renamed = false
        if (!following) return
        val bytes = primary.readAll(home.resolve(Manifest.NAME))
        queue { follow(bytes) }
    }

    override fun delete(path: Path) {
        primary.delete(path)
        queue {
            grown.remove(path)
            doomed.add(path)
            if (!behind) deleteDoomed()
        }
    }

    override fun mend(path: Path, into: Path): Boolean = copyWhole(replica, mirrored(path), primary, into)

    override fun close() {
        worker.shutdown()
        if (!worker.awaitTermination(CLOSE_SECONDS, TimeUnit.SECONDS)) {
            logger.warning("The copy of the database is behind. It catches up after the next start.")
            val _ = worker.shutdownNow()
        }
    }

    // region On the worker

    private fun bringUpToDate() {
        following = true
        doomed.clear()
        replica.createDirectories(Manifest.segmentsDirectory(copy))
        requireOurs()

        val bytes = primary.readAll(home.resolve(Manifest.NAME))
        val files = filesOf(home, Manifest.of(home, bytes, vault))
        for (path in files) {
            val same = path.fileName.toString().endsWith(Manifest.SEGMENT_SUFFIX) && sameTail(path)
            if (!same) doomed.add(path)
        }
        val known = files.mapTo(HashSet()) { mirrored(it) }
        for (path in inCopy()) if (path !in known) doomed.add(home.resolve(copy.relativize(path)))
        follow(bytes)
        if (!behind) logger.info("The copy of the database in $copy is up to date.")
    }

    /**
     * Makes the copy what [bytes], a manifest, says it is.
     */
    private fun follow(bytes: ByteArray) {
        val there = inCopy().toHashSet()
        behind = true
        for (path in filesOf(home, Manifest.of(home, bytes, vault))) {
            if (path !in doomed && mirrored(path) in there) continue
            // Gone already: then a newer manifest, which does not name it, is on its way
            if (!copyWhole(primary, path, replica, mirrored(path))) return
            doomed.remove(path)
        }
        replica.syncDirectory(Manifest.segmentsDirectory(copy))
        publish(replica, copy, bytes)
        behind = false
        deleteDoomed()
    }

    private fun inCopy(): List<Path> = (replica.list(copy) + replica.list(Manifest.segmentsDirectory(copy))).filter { path ->
        val name = path.fileName.toString()
        name.endsWith(Manifest.LOG_SUFFIX) || name.endsWith(Manifest.SEGMENT_SUFFIX) || name.endsWith(PART)
    }

    private fun deleteDoomed() {
        for (path in doomed) replica.delete(mirrored(path))
        doomed.clear()
    }

    private fun grow(path: Path) {
        val until = grown.remove(path) ?: return
        val to = mirrored(path)
        val have = replica.size(to).coerceAtLeast(0)
        if (have >= until) return
        if (!primary.exists(path)) {
            doomed.add(path)
            return
        }
        primary.read(path).use { source ->
            replica.write(to, fresh = false).use { sink ->
                pour(source, have, until, sink)
                sink.sync()
            }
        }
        if (have == 0L) replica.syncDirectory(copy)
    }

    private fun sameTail(path: Path): Boolean {
        val size = primary.size(path)
        if (size < TAIL || replica.size(mirrored(path)) != size) return false
        return tailOf(primary, path, size).contentEquals(tailOf(replica, mirrored(path), size))
    }

    private fun tailOf(disk: Disk, path: Path, size: Long): ByteArray = disk.read(path).use { source ->
        val buffer = ByteBuffer.allocate(TAIL)
        while (buffer.hasRemaining()) if (source.read(buffer, size - TAIL + buffer.position()) <= 0) break
        buffer.array()
    }

    // endregion

    // region The queue

    private fun queue(work: () -> Unit) {
        if (!following) return
        if (waiting.get() > MAX_WAITING) return fail(IOException("It is $MAX_WAITING steps behind."))
        enqueue(0) { if (following) work() }
    }

    private fun enqueue(delayMillis: Long, work: () -> Unit) {
        waiting.incrementAndGet()
        try {
            worker.schedule({
                try {
                    work()
                } catch (e: Throwable) {
                    fail(e)
                } finally {
                    waiting.decrementAndGet()
                }
            }, delayMillis, TimeUnit.MILLISECONDS)
        } catch (_: RejectedExecutionException) {
            waiting.decrementAndGet()
        }
    }

    private fun fail(e: Throwable) {
        following = false
        grown.clear()
        if (e is IllegalStateException) {
            logger.log(Level.SEVERE, "The database is not being copied. ${e.message}")
            return
        }
        logger.log(Level.WARNING, "Could not write the copy of the database (${e.reason()}). The database itself is fine. Trying again.", e)
        enqueue(retryMillis) { bringUpToDate() }
    }

    // endregion

    private fun mirrored(path: Path): Path = copy.resolve(home.relativize(path))

    private fun filesOf(directory: Path, manifest: Manifest): List<Path> =
        manifest.segments.map { Manifest.segmentPath(directory, it.id) } + manifest.walIds.map { Manifest.walPath(directory, it) }

    private fun publish(disk: Disk, directory: Path, bytes: ByteArray) {
        val temp = directory.resolve("${Manifest.NAME}.tmp")
        disk.write(temp, fresh = true).use { out ->
            out.write(bytes, 0, bytes.size)
            out.sync()
        }
        disk.replace(temp, directory.resolve(Manifest.NAME))
        disk.syncDirectory(directory)
    }

    private fun copyWhole(from: Disk, source: Path, to: Disk, target: Path): Boolean {
        if (!from.exists(source)) return false
        val part = target.resolveSibling("${target.fileName}$PART")
        from.read(source).use { input ->
            to.write(part, fresh = true).use { sink ->
                pour(input, 0, input.size, sink)
                sink.sync()
            }
        }
        to.replace(part, target)
        return true
    }

    private fun pour(source: Disk.Source, from: Long, until: Long, sink: Disk.Sink) {
        val buffer = ByteBuffer.allocate(CHUNK)
        var at = from
        while (at < until) {
            buffer.clear().limit(minOf(CHUNK.toLong(), until - at).toInt())
            val read = source.read(buffer, at)
            if (read <= 0) throw IOException("A file ended at $at, $until bytes were expected.")
            sink.write(buffer.array(), 0, read)
            at += read
        }
    }

    private inner class LogSink(private val sink: Disk.Sink, private val path: Path, private var size: Long) : Disk.Sink {
        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            sink.write(bytes, offset, length)
            size += length
        }

        // Only what is on the disk for good is told: the copy must never know more than the original remembers
        override fun sync() {
            sink.sync()
            if (following && grown.put(path, size) == null) queue { grow(path) }
        }

        override fun close() = sink.close()
    }

    private inner class SegmentSink(private val sink: Disk.Sink, private val path: Path) : Disk.Sink {
        private var closed = false

        override fun write(bytes: ByteArray, offset: Int, length: Int) = sink.write(bytes, offset, length)

        override fun sync() = sink.sync()

        override fun close() {
            sink.close()
            if (closed) return
            closed = true
            queue {
                if (copyWhole(primary, path, replica, mirrored(path))) doomed.remove(path)
            }
        }
    }

    companion {
        private const val PART = ".part"
        private const val RESTORING = "tracel.restoring"
        private const val CHUNK = 1 shl 18
        private const val TAIL = 64
        private const val MAX_WAITING = 10_000
        private const val RETRY_MILLIS = 60_000L
        private const val CLOSE_SECONDS = 60L
    }
}
