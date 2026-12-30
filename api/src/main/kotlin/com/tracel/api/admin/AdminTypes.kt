package com.tracel.api.admin

import java.nio.file.Path
import java.time.Instant
import java.util.*

/**
 * A kind of history that a purge may take.
 *
 * Everything else, the item ledger included, is state and stays.
 *
 * @since 1.0.x
 */
public enum class PurgeCategory {
    /**
     * Block and entity changes in the world.
     */
    BLOCKS,

    /**
     * Item movements.
     */
    ITEMS,

    /**
     * Container layouts over time, and the visits that opened them.
     */
    CONTAINERS,

    /**
     * What was said and typed, and who joined and disconnected.
     */
    EVENTS,
}

/**
 * What to purge: [categories], narrowed by whatever of [before], [world] and [player] is set.
 *
 * Warning: with nothing set, it names the whole history: every category, world, player and age.
 *
 * A record that misses any of it stays.
 *
 * @property categories the kinds of history to take, all of them by default; never empty.
 * @property before only what is older than this, or `null` for any age.
 * @property world only what happened in the world of this ID, or `null` for every world.
 * @property player only what this player did, or `null` for everybody.
 *
 * @throws IllegalArgumentException when [categories] is empty, or has [PurgeCategory.CONTAINERS]
 * while [player] is set.
 *
 * @since 1.0.x
 */
public data class PurgeRequest(
    public val categories: Set<PurgeCategory> = PurgeCategory.entries.toSet(),
    public val before: Instant? = null,
    public val world: UUID? = null,
    public val player: UUID? = null,
) {
    init {
        require(categories.isNotEmpty()) { "A purge of no category purges nothing." }
        require(PurgeCategory.CONTAINERS !in categories || player == null) {
            "A container layout is nobody's doing, so it cannot be purged by player."
        }
    }
}

/**
 * One category's share of a purge: [matched] of its [total] records,
 * in [rows] rows that took [bytes] of disk.
 *
 * @property total how many records the category holds.
 * @property matched how many of them the request names.
 * @property rows how many rows those are in the store, indexes included.
 * @property bytes how much disk they take.
 *
 * @since 1.0.x
 */
public data class PurgeTally(
    public val total: Long,
    public val matched: Long,
    public val rows: Long,
    public val bytes: Long,
)

/**
 * What a partial purge took, or would take.
 *
 * @property tallies the share of each category.
 * @property oldest when the oldest matched record is from, or `null` when nothing matched.
 * @property newest when the newest matched record is from, or `null` when nothing matched.
 *
 * @since 1.0.x
 */
public data class PurgeReport(
    public val tallies: Map<PurgeCategory, PurgeTally>,
    public val oldest: Instant?,
    public val newest: Instant?,
) {
    /**
     * Records matched, all categories.
     */
    public val matched: Long get() = tallies.values.sumOf { it.matched }

    /**
     * Rows taken, indexes included.
     */
    public val rows: Long get() = tallies.values.sumOf { it.rows }

    /**
     * Disk freed.
     */
    public val bytes: Long get() = tallies.values.sumOf { it.bytes }
}

/**
 * What a purge of everything threw away.
 *
 * @property rows how many rows were thrown away.
 * @property bytes how much disk they took.
 * @property oldest when the oldest record was from, or `null` for an empty history.
 * @property newest when the newest record was from, or `null` for an empty history.
 *
 * @since 1.0.x
 */
public data class PurgeSummary(
    public val rows: Long,
    public val bytes: Long,
    public val oldest: Instant?,
    public val newest: Instant?,
)

/**
 * A snapshot file in the export directory.
 *
 * @property name the file name, for [Admin.importSnapshot].
 * @property file where it is.
 * @property bytes its size.
 *
 * @since 1.0.x
 */
public data class Snapshot(public val name: String, public val file: Path, public val bytes: Long)

/**
 * What an export wrote, or an import read.
 *
 * @property rows how many rows went over.
 * @property bytes how many bytes they took.
 * @property file the snapshot.
 * @property oldest when the oldest record is from, or `null` for an empty history.
 * @property newest when the newest record is from, or `null` for an empty history.
 *
 * @since 1.0.x
 */
public data class TransferSummary(
    public val rows: Long,
    public val bytes: Long,
    public val file: Path,
    public val oldest: Instant?,
    public val newest: Instant?,
)

/**
 * Asked while a snapshot is imported.
 *
 * @since 1.0.x
 */
public interface ImportControl {
    /**
     * Whether the admin asked to stop.
     *
     * Asked while the file is still being checked.
     *
     * @return `true` to stop; nothing has changed by then.
     */
    public fun stopRequested(): Boolean

    /**
     * Called just before the old history is replaced. `false` means it is too late for
     * the import to go on, or it was stopped in the meantime.
     *
     * @return `true` to go on.
     */
    public fun commit(): Boolean
}
