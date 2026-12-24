package com.tracel.storage.admin

import com.tracel.engine.store.admin.Around
import com.tracel.engine.store.admin.CaptureHealth
import com.tracel.engine.store.admin.ExportSummary
import com.tracel.engine.store.admin.PurgeReport
import com.tracel.engine.store.admin.PurgeSpec
import com.tracel.engine.store.admin.PurgeSummary
import com.tracel.engine.store.admin.StoreAdmin
import com.tracel.engine.store.admin.StoreReport
import com.tracel.engine.store.admin.StoreWorkbench
import com.tracel.engine.store.admin.WritesStop
import com.tracel.storage.TracelStorage
import com.tracel.storage.chrono.Chrono
import com.tracel.storage.codec.History
import com.tracel.storage.format.StoreFormat
import java.nio.file.Path

/**
 * What an operator can do to the stored history besides reading and appending it: look at it, shrink it,
 * move it in and out, and shut it down.
 */
class StoredStoreAdmin(
    private val storage: TracelStorage,
    private val chrono: Chrono = Chrono.of(storage),
) : StoreAdmin {
    override val workbench: StoreWorkbench by lazy { StoredWorkbench(storage, chrono) }

    override val capture: CaptureHealth = object : CaptureHealth {
        override val dropped: Long get() = storage.ring.dropped
        override val ringFull: Long get() = storage.ring.ringFull
        override val backlog: Long get() = storage.ring.backlog
        override suspend fun awaitApplied(timeoutMs: Long): Boolean = storage.ring.awaitApplied(timeoutMs)
    }

    override val liveBytes: Long get() = storage.engine.stats().liveBytes

    override val formatVersion: String get() = StoreFormat.CURRENT.toString()

    override val writesStopped: WritesStop?
        get() = storage.engine.stopped?.let { stop ->
            val cause = stop.cause ?: stop
            WritesStop(stop.since, stop.fatal, cause.message ?: cause.javaClass.simpleName)
        }

    override fun report(): StoreReport {
        val engine = storage.engine
        fun rows(kind: Int) = engine.history(kind).sumOf { it.entries }
        val segments = listOf(History.BLOCKS, History.ITEMS, History.EVENTS, History.CONTAINERS)
            .flatMap(engine::history)
        return StoreReport(
            blockRows = rows(History.BLOCKS),
            itemRows = rows(History.ITEMS),
            eventRows = rows(History.EVENTS),
            containerRows = rows(History.CONTAINERS),
            oldestMillis = segments.filter { it.entries > 0 }.minOfOrNull { it.windowStartMillis },
            liveBytes = liveBytes,
        )
    }

    override suspend fun previewPurge(spec: PurgeSpec): PurgeReport = previewPurge(storage, spec)

    override suspend fun purgeSome(spec: PurgeSpec, around: Around): PurgeReport = purgeSome(storage, spec, around)

    override suspend fun purgeAll(): PurgeSummary = purgeAll(storage)

    override suspend fun exportTo(to: Path, stopped: () -> Boolean): ExportSummary = exportTo(storage, to, stopped)

    override suspend fun importFrom(
        from: Path,
        stopped: () -> Boolean,
        commit: () -> Boolean,
    ): ExportSummary =
        importFrom(storage, from, stopped, commit)

    override fun closeAfter(timeoutMillis: Long, last: suspend () -> Unit): Boolean =
        storage.closeAfter(timeoutMillis, last)
}
