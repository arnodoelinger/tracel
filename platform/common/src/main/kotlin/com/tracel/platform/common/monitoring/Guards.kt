package com.tracel.platform.common.monitoring

import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.engine.store.admin.WritesStop
import com.tracel.platform.common.server.Platform
import com.tracel.platform.common.util.units.BYTES_PER_MIB
import com.tracel.platform.common.util.units.toGib
import java.nio.file.Path
import java.util.*
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*

private const val DISK_CHECK_MILLIS = 10_000L
private const val GUARD_CHECK_MILLIS = 1_000L

public const val WRITES_STOPPED_GRACE_MILLIS: Long = 30_000L

/**
 * A disk that is so full the `Tracel` cannot write to it anymore.
 */
public class CriticalDiskSpace(message: String) : IllegalStateException(message)

/**
 * Keeps the server off a disk with nowhere to write: with almost no room left it will not start,
 * and a server running when it gets there is stopped.
 */
public object DiskGuard {
    /**
     * Refuses to go on if the disk [database] lives on is below the line.
     *
     * Run before anything is opened.
     */
    public fun requireRoom(database: Path) {
        val [free, total] = spaceOf(database)
        if (DiskLevel.fatal(free, total)) throw CriticalDiskSpace(message(free, total, starting = true))
    }

    /**
     * Looks at the disk every few seconds, and stops the server when it falls below the line.
     */
    public fun start(platform: Platform, scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            delay(DISK_CHECK_MILLIS.milliseconds)
            val [free, total] = spaceOf(platform.database)
            if (!DiskLevel.fatal(free, total)) continue
            platform.logger.severe(message(free, total, starting = false))
            platform.stop()
            return@launch
        }
    }

    private fun spaceOf(database: Path): Pair<Long, Long> {
        val place = generateSequence(database.toAbsolutePath().toFile()) { it.parentFile }.firstOrNull { it.exists() } ?: database.toFile()
        return place.usableSpace to place.totalSpace
    }

    private fun message(free: Long, total: Long, starting: Boolean): String {
        val left = "%d MB of %.1f GB".format(Locale.ENGLISH, free / BYTES_PER_MIB, total.toGib())
        val what = if (starting) "The server will not start" else "Stopping the server"
        return "Disk almost full: only $left is free where Tracel keeps its database. $what, because there is " +
                "nowhere to write history. Delete files you don't need, then start the server again or run \"/tracel data purge\"."
    }
}

/**
 * Stops the server when something went wrong and `Tracel` cannot write history anymore.
 */
public object StorageGuard {
    /**
     * Looks at the store every second.
     */
    public fun start(platform: Platform, scope: CoroutineScope, store: StoreAdmin, entities: EntityCaptureQueue): Job = scope.launch {
        fun lost() = store.capture.dropped + entities.overflowed
        val lostBefore = lost()
        while (isActive) {
            delay(GUARD_CHECK_MILLIS.milliseconds)
            val why = verdict(store.writesStopped, lost() - lostBefore, System.currentTimeMillis()) ?: continue
            platform.logger.severe("$why The server has been stopped to prevent further damage.")
            platform.stop()
            return@launch
        }
    }

    /**
     * Why the server has to go down now, or `null` if it does not.
     */
    public fun verdict(stop: WritesStop?, lost: Long, now: Long): String? = when {
        stop != null && stop.fatal ->
            "Fatal error: the disk failed (${stop.reason}). History can no longer be written."

        stop != null && now - stop.since >= WRITES_STOPPED_GRACE_MILLIS ->
            "Fatal error: the disk has refused writes for ${(now - stop.since) / 1000} s (${stop.reason}). History can no longer be written."

        lost > 0 ->
            "Fatal error: $lost captured events were lost. History has a hole in it."

        else -> null
    }
}
