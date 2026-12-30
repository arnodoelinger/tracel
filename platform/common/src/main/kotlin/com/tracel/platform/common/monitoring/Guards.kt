package com.tracel.platform.common.monitoring

import java.util.logging.Logger
import com.tracel.engine.store.admin.HistoryDamaged
import com.tracel.engine.common.io.logOf
import com.tracel.engine.common.io.reason
import com.tracel.engine.common.io.report
import com.tracel.engine.common.io.Trouble
import com.tracel.engine.common.io.attempt
import com.tracel.engine.common.io.failed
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

private const val DISK_CHECK_MILLIS = 1_000L
private const val GUARD_CHECK_MILLIS = 50L
private const val FILES_CHECK_EVERY = 20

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
     * Looks at the disk every second, and stops the server when it falls below the line.
     */
    public fun start(platform: Platform, scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            delay(DISK_CHECK_MILLIS.milliseconds)
            val [free, total] = spaceOf(platform.database)
            if (!DiskLevel.fatal(free, total)) continue
            logOf<DiskGuard>().report(Trouble.TRACEL_DIED, message(free, total, starting = false))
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
        return "the disk is almost full, only $left is free where Tracel keeps its database. $what, because there is " +
                "nowhere to write history. Delete files you don't need, then start the server again or run \"/tracel data purge\"."
    }
}

/**
 * Says that `Tracel` died of [damage], and what to do.
 */
public fun Logger.report(damage: HistoryDamaged): Unit = report(
    Trouble.TRACEL_DIED,
    "the database is damaged, a part of the history is gone.",
    "File" to damage.file,
    "Problem" to damage.problem,
    "Try" to "putting back the whole \"database\" folder from a backup. To start with an empty history, move it away",
)

/**
 * Stops the server when something went wrong and `Tracel` cannot write history anymore.
 */
public object StorageGuard {
    /**
     * Looks at the store many times a second, and at its files every second.
     */
    public fun start(platform: Platform, scope: CoroutineScope, store: StoreAdmin, entities: EntityCaptureQueue): Job = scope.launch {
        fun lost() = store.capture.dropped + entities.overflowed
        val lostBefore = lost()
        var checks = 0
        while (isActive) {
            delay(GUARD_CHECK_MILLIS.milliseconds)
            val stop = store.writesStopped
            val damage = if (stop != null || checks++ % FILES_CHECK_EVERY == 0) {
                attempt { withContext(Dispatchers.IO) { store.damage() } }
                    .onFailure { logOf<StorageGuard>().failed("Could not look at the database files", it) }
                    .getOrNull()
            } else null
            if (damage != null) logOf<StorageGuard>().report(damage)
            else logOf<StorageGuard>().report(
                Trouble.TRACEL_DIED,
                "${verdict(stop, lost() - lostBefore) ?: continue} The server is stopped to prevent further damage.",
                failure = stop?.cause,
            )
            platform.stop()
            return@launch
        }
    }

    /**
     * Why the server has to go down now, or `null` if it does not.
     */
    public fun verdict(stop: WritesStop?, lost: Long): String? = when {
        stop != null ->
            "history can no longer be written (${stop.cause.reason()})."

        lost > 0 ->
            "$lost captured events were lost. History has a hole in it."

        else -> null
    }
}
