package com.tracel.api.admin

import com.tracel.api.result.Result
import java.nio.file.Path

/**
 * What only an admin does to the stored history: purge, export and import snapshots,
 * move another plugin's history over, and look at how the store is doing.
 *
 * Purging and importing cannot be undone, so the `admin` grant is not enough: it exists only while
 * the admin allows destructive operations in `config.toml` for every plugin at once, and it is off
 * by default:
 *
 * ```
 * [api]
 * allow-destructive = true
 * ```
 *
 * Every call answers [AdminError.Revoked] once the connection is closed, and [AdminError.Failed]
 * when it broke.
 *
 * @since 1.0.x
 */
public interface Admin {
    /**
     * Where snapshots are written and read.
     */
    public val exportDirectory: Path

    /**
     * The disk the history takes right now.
     *
     * In bytes.
     */
    public val storeBytes: Long

    /**
     * Moving another plugin's history over.
     */
    public val migration: Migration

    /**
     * How the store is doing. A late capture queue is waited out for a few seconds
     * so its lag can be measured.
     *
     * What [`/tracel status`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#26-status)
     * shows is made of it.
     *
     * @return a reading of this moment.
     */
    public suspend fun status(): Result<StoreStatus, AdminError>

    /**
     * What [request] would take, once the last captures are on disk. Takes nothing.
     *
     * @param request what would be purged.
     *
     * @return what it would take.
     */
    public suspend fun previewPurge(request: PurgeRequest): Result<PurgeReport, AdminError>

    /**
     * Takes what [request] names, a slice at a time between rollbacks.
     *
     * Warning: there is no undoing it.
     *
     * [onStart] is called once the purge holds its place, and [onWait] if it must wait
     * for a rollback to end.
     *
     * Fails with [AdminError.Busy] when another purge, import or migration is running.
     *
     * @param request what to purge.
     * @param onStart called once, before anything is taken.
     * @param onWait called when a rollback is in the way.
     *
     * @return what it took.
     *
     * @see previewPurge
     */
    public suspend fun purge(
        request: PurgeRequest,
        onStart: () -> Unit = {},
        onWait: () -> Unit = {},
    ): Result<PurgeReport, AdminError>

    /**
     * Takes all of it, once no rollback or undo is running. [onWait] is called
     * once if one is.
     *
     * Warning: there is no undoing it.
     *
     * Fails with [AdminError.Busy] when another purge, import or migration is running.
     *
     * @param onWait called when a rollback or undo is in the way.
     *
     * @return what was thrown away.
     */
    public suspend fun purgeEverything(onWait: () -> Unit = {}): Result<PurgeSummary, AdminError>

    /**
     * Writes a snapshot of the history to the export directory; [stopped] is asked while
     * the file is checked.
     *
     * Fails with:
     * - [AdminError.Stopped] when [stopped] answered `true`;
     * - [AdminError.Denied] when the export directory cannot be written to;
     * - [AdminError.NoSpace] when the disk is full.
     *
     * @param stopped answers `true` to call it off.
     *
     * @return what was written, and to which file.
     */
    public suspend fun export(stopped: () -> Boolean = { false }): Result<TransferSummary, AdminError>

    /**
     * The snapshot called [name] in the export directory.
     *
     * Fails with [AdminError.BadName] when there is no such file, or [name] is not a plain file
     * name.
     *
     * @param name the file name, `.tracel` included.
     */
    public suspend fun snapshot(name: String): Result<Snapshot, AdminError>

    /**
     * Replaces the history with snapshot [name], and forgets what caches remember
     * of the old one.
     *
     * Warning: there is no undoing it; [export] first if the current history matters.
     *
     * [onStart] is called once the import holds its place.
     *
     * Nothing else may purge, import or roll back meanwhile.
     *
     * Fails with:
     * - [AdminError.BadName] when there is no such snapshot;
     * - [AdminError.Busy] when another purge, import, migration or rollback is running;
     * - [AdminError.Stopped] when [control] called it off.
     *
     * @param name the file name, `.tracel` included.
     * @param control can call the import off until the old history is replaced.
     * @param onStart called once, before the file is read.
     *
     * @return what was read.
     */
    public suspend fun importSnapshot(
        name: String,
        control: ImportControl,
        onStart: () -> Unit = {},
    ): Result<TransferSummary, AdminError>
}
