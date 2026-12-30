package com.tracel.api.rollback


/**
 * A rollback that ran. [Rollbacks.undo] with its [job] takes it back.
 *
 * @since 1.0.x
 */
public interface RollbackApplied {
    /**
     * The job, for [Rollbacks.undo], good after a restart too.
     */
    public val job: RollbackJobId

    /**
     * Blocks and entities it changed.
     */
    public val changed: Int

    /**
     * Of [changed], the ones it put back.
     */
    public val restored: Int

    /**
     * Of [changed], the ones it took away: blocks turned to air, entities removed.
     */
    public val removed: Int

    /**
     * What it did to items.
     */
    public val balance: ItemBalance

    /**
     * Addon records it took back outside the world.
     */
    public val foreign: Int

    /**
     * How many history records it took back.
     */
    public val records: Int

    /**
     * Blocks and entities it left alone: changed since, out of reach.
     */
    public val skipped: Int

    /**
     * Blocks it put back over somebody's later change.
     */
    public val overwritten: Int

    /**
     * Whether every item went where it had to.
     */
    public val itemsRestored: Boolean
}

/**
 * A rollback that was taken back.
 *
 * @property job the rollback that was taken back.
 * @property changed blocks and entities the undo changed.
 * @property skipped blocks and entities it left alone.
 * @property itemsRestored whether every item went where it had to.
 *
 * @since 1.0.x
 */
public data class RollbackUndone(
    public val job: RollbackJobId,
    public val changed: Int,
    public val skipped: Int,
    public val itemsRestored: Boolean,
)
