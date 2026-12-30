package com.tracel.api.admin

import java.nio.file.Path
import java.time.Duration
import java.time.Instant

/**
 * The automatic purge.
 *
 * Off unless asked, and how long each category is kept; `null` is for ever.
 *
 * The admin sets it in [`[purge]`](https://github.com/arnodoelinger/tracel/wiki/%C2%A73.-Configuration#313-purge)
 * of the config.
 *
 * @since 1.0.x
 */
public data class AutoPurgeStatus(
    /**
     * Whether it runs at all.
     */
    public val enabled: Boolean,

    /**
     * How often it runs.
     */
    public val interval: Duration,

    /**
     * How long each category is kept, `null` for ever.
     */
    public val keep: Map<PurgeCategory, Duration?>,

    /**
     * When it last finished since the server started, or `null` if it has not yet.
     */
    public val last: Instant?,
)

/**
 * How the store is doing right now.
 *
 * See [`/tracel status`](https://github.com/arnodoelinger/tracel/wiki/%C2%A72.-Features#26-status),
 * which shows the same.
 *
 * @since 1.0.x
 */
public data class StoreStatus(
    /**
     * When this was read.
     */
    public val at: Instant,

    /**
     * Block and entity changes in history.
     */
    public val blockRows: Long,

    /**
     * Item moves in history.
     */
    public val itemRows: Long,

    /**
     * Events in history: chat, commands, joins and the like.
     */
    public val eventRows: Long,

    /**
     * About when the oldest record is from, or `null` for an empty history.
     */
    public val oldest: Instant?,

    /**
     * How much history takes on disk.
     */
    public val databaseBytes: Long,

    /**
     * Free bytes on the disk history is on.
     */
    public val diskFree: Long,

    /**
     * The size of that disk in bytes.
     */
    public val diskTotal: Long,

    /**
     * Captured changes that waited to be written at that moment.
     *
     * It is never quite zero on a busy server. Growing from one reading to the next means
     * the disk cannot keep up.
     */
    public val queued: Int,

    /**
     * Records written per second over the last minute, or `null` right after a start.
     */
    public val writesPerSecond: Double?,

    /**
     * Rollbacks being applied right now: for each, how many records it takes back.
     */
    public val rollbacks: List<Long>,

    /**
     * The automatic purge and how it is set.
     */
    public val autoPurge: AutoPurgeStatus,

    /**
     * How far history is behind the world: how long it took to write everything
     * captured before this was asked.
     */
    public val lagMillis: Long?,

    /**
     * Whether the wait for [lagMillis] was given up. The real lag is then longer
     * than it says.
     */
    public val lagBeyondProbe: Boolean,

    /**
     * Milliseconds the server spends on a tick on average, or `null` where it does not
     * tell, as on `Folia`.
     */
    public val mspt: Double?,

    /**
     * Whether this `Minecraft` version is newer than any `Tracel` was tested on.
     *
     * It works, but blocks or items new in that version may be logged wrong.
     */
    public val forwardCompatible: Boolean,

    /**
     * Version of the database format, like `1.1`.
     *
     * It is not the version of `Tracel`: most releases leave it as it was.
     */
    public val format: String,

    /**
     * Since when nothing can be written, because the disk is full or failed; `null` while
     * all is well.
     */
    public val writesStopped: Instant? = null,

    /**
     * Whether history is encrypted on disk.
     *
     * Set by `encryption` in `config.toml`.
     */
    public val encrypted: Boolean = false,

    /**
     * Where the second copy of history is kept, or `null` without one.
     *
     * Set by `mirror` in `config.toml`.
     */
    public val mirror: Path? = null,
)
