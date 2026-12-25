package com.tracel.platform.paper.services

import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.engine.store.admin.WritesStop
import com.tracel.platform.common.monitoring.DiskLevel
import com.tracel.platform.common.util.units.toGib
import com.tracel.platform.paper.TracelPlugin
import com.tracel.platform.paper.bukkit.server.killServer
import java.io.File
import java.util.*
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.*

private const val DISK_CHECK_MILLIS = 10_000L
private const val GUARD_CHECK_MILLIS = 1_000L

const val WRITES_STOPPED_GRACE_MILLIS = 30_000L

/**
 * A disk that is so full the `Tracel` cannot write to it anymore.
 */
class CriticalDiskSpace(message: String) : IllegalStateException(message)

/**
 * Keeps the server off a disk with nowhere to write: with almost no room left it will not start, and a server
 * running when it gets there is stopped.
 */
internal object DiskGuard {
    /**
     * Refuses to go on if the disk [database] lives on is below the line. Run before anything is opened.
     */
    fun requireRoom(database: File) {
        val [free, total] = spaceOf(database)
        if (DiskLevel.fatal(free, total)) throw CriticalDiskSpace(message(free, total, starting = true))
    }

    /**
     * Looks at the disk every few seconds, and stops the server when it falls below the line.
     */
    fun start(plugin: TracelPlugin, scope: CoroutineScope, database: File): Job = scope.launch {
        while (isActive) {
            delay(DISK_CHECK_MILLIS.milliseconds)
            val [free, total] = spaceOf(database)
            if (!DiskLevel.fatal(free, total)) continue
            plugin.logger.severe(message(free, total, starting = false))
            killServer(plugin)
            return@launch
        }
    }

    private fun spaceOf(database: File): Pair<Long, Long> {
        val place = generateSequence(database.absoluteFile) { it.parentFile }.firstOrNull { it.exists() } ?: database
        return place.usableSpace to place.totalSpace
    }

    private fun message(free: Long, total: Long, starting: Boolean): String {
        val left = "%.2f%% (%.1f of %.1f GB)".format(Locale.ENGLISH, free * 100.0 / total, free.toGib(), total.toGib())
        val what = if (starting) "The server will not start" else "Stopping the server"
        return "Disk almost full: only $left free where Tracel keeps its database. $what, because there is " +
                "nowhere to write history. Delete files you don't need, then start the server again or run \"/tracel data purge\"."
    }
}

/**
 * Stops the server when something went wrong and `Tracel` cannot write history anymore.
 */
internal object StorageGuard {
    /**
     * Looks at the store every second.
     */
    fun start(plugin: TracelPlugin, scope: CoroutineScope, store: StoreAdmin, entities: EntityCaptureQueue): Job = scope.launch {
        fun lost() = store.capture.dropped + entities.overflowed
        val lostBefore = lost()
        while (isActive) {
            delay(GUARD_CHECK_MILLIS.milliseconds)
            val why = verdict(store.writesStopped, lost() - lostBefore, System.currentTimeMillis()) ?: continue
            plugin.logger.severe("$why The server has been stopped to prevent further damage.")
            killServer(plugin)
            return@launch
        }
    }

    /**
     * Why the server has to go down now, or `null` if it does not.
     */
    fun verdict(stop: WritesStop?, lost: Long, now: Long): String? = when {
        stop != null && stop.fatal ->
            "Fatal error: the disk failed (${stop.reason}). History can no longer be written."

        stop != null && now - stop.since >= WRITES_STOPPED_GRACE_MILLIS ->
            "Fatal error: the disk has refused writes for ${(now - stop.since) / 1000} s (${stop.reason}). History can no longer be written."

        lost > 0 ->
            "Fatal error: $lost captured events were lost. History has a hole in it."

        else -> null
    }
}
