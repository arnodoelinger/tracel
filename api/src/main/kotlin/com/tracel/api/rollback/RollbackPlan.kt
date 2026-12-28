package com.tracel.api.rollback

import com.tracel.api.Unstable
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import java.time.Instant

/**
 * What a rollback is about to do, as its `preview` block sees it.
 *
 * @since 1.0.x
 */
@Unstable
public interface RollbackPlan {
    /**
     * Block and entity steps it takes.
     */
    public val blocks: Int

    /**
     * Of [blocks], the steps that put something back.
     */
    public val restores: Int

    /**
     * Of [blocks], the steps that take something away.
     */
    public val removals: Int

    /**
     * Entities it brings back.
     */
    public val entities: Int

    /**
     * The entities it brings back, counted by type.
     */
    public val entityTypes: Map<NamespacedName, Int>

    /**
     * The blocks it sets, for showing them before they are.
     */
    public val blockChanges: List<PlannedBlock>

    /**
     * What happens to items.
     */
    public val balance: ItemBalance

    /**
     * `false` when some history was still on its way to disk when it was planned,
     * so the newest may be missing.
     */
    public val complete: Boolean

    /**
     * Records it takes back that came from a `CoreProtect` import.
     */
    public val imported: Int

    /**
     * Addon records it takes back outside the world, through their `Reversible`.
     */
    public val foreign: Int

    /**
     * What it does about the time before `Tracel` was here, or `null` when it stays within history.
     */
    public val beyondHistory: BeyondHistory?

    /**
     * True when there is nothing to do.
     */
    public val isEmpty: Boolean

    /**
     * Gets the world ready for the same rollback to come: parses the blocks it
     * writes and loads the chunks it touches, writing nothing.
     *
     * Worth it for a plan that was declined to ask somebody first.
     */
    public suspend fun warm()
}

/**
 * A rollback that reaches back to before history, which begins at [began]: [blocks] become what
 * the world was generated with, and nothing but the rollback itself remembers what they were.
 *
 * [kept] containers stay, because `Tracel` never saw how their items got there.
 *
 * @since 1.0.x
 */
@Unstable
public data class BeyondHistory(
    public val began: Instant,
    public val blocks: Int,
    public val kept: Int,
)

/**
 * Items a rollback moves: [taken] items go back, [unmade] crafts come apart,
 * [minted] items are made anew.
 *
 * @since 1.0.x
 */
@Unstable
public data class ItemBalance(public val taken: Int, public val unmade: Int, public val minted: Int)

/**
 * A block a rollback sets: [becomes] is what it will be, [was] what it is
 * expected to be now.
 *
 * Both as block data.
 *
 * @since 1.0.x
 */
@Unstable
public data class PlannedBlock(public val place: BlockPlace, public val becomes: String, public val was: String)
