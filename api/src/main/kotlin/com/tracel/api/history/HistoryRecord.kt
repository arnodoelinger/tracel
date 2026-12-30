package com.tracel.api.history

import com.tracel.api.actor.Actor
import com.tracel.api.item.ItemHolder
import com.tracel.api.item.ItemKind
import com.tracel.api.world.BlockPlace
import com.tracel.api.world.NamespacedName
import java.time.Instant
import java.util.*

/**
 * One thing that happened, as history keeps it.
 *
 * @since 1.0.x
 */
public sealed interface HistoryRecord {
    /**
     * When it happened.
     */
    public val at: Instant

    /**
     * Who did it, or `null` when history does not know.
     */
    public val actor: Actor?

    /**
     * Why it happened.
     */
    public val cause: CauseKind

    /**
     * When a rollback took it back, or `null` while it stands.
     */
    public val rolledBack: Instant?

    /**
     * Where it happened, or `null` for what happened nowhere in particular.
     */
    public val place: BlockPlace?

    /**
     * Where this record sits in history. A [History] page that starts here
     * starts just past it.
     */
    public val cursor: HistoryCursor
}

/**
 * A block changing. [before] and [after] are block data as
 * `Bukkit.createBlockData` reads it, `minecraft:oak_stairs[facing=east,...]`.
 *
 * @property action what was done to the block.
 * @property before what the block was.
 * @property after what it became.
 * @property beforeText what a sign said before, or `null` when this is not a [ActionKind.SIGN_EDIT].
 * @property afterText what a sign said after, or `null` when this is not a [ActionKind.SIGN_EDIT].
 *
 * @since 1.0.x
 */
public data class BlockRecord(
    override val at: Instant,
    override val actor: Actor?,
    override val cause: CauseKind,
    override val rolledBack: Instant?,
    override val place: BlockPlace,
    override val cursor: HistoryCursor,
    public val action: ActionKind,
    public val before: String,
    public val after: String,
    public val beforeText: String? = null,
    public val afterText: String? = null,
) : HistoryRecord

/**
 * An entity appearing, going away or changing in place. [place] is the block
 * it was in.
 *
 * @property action what happened to the entity.
 * @property entity ID of the entity.
 * @property type its type, as e.g., `minecraft:zombie`.
 * @property existedBefore whether it was there before.
 * @property existsAfter whether it is there after.
 * @property leashedBefore whether it was on a leash before.
 * @property leashedAfter whether it is on a leash after.
 *
 * @since 1.0.x
 */
public data class EntityRecord(
    override val at: Instant,
    override val actor: Actor?,
    override val cause: CauseKind,
    override val rolledBack: Instant?,
    override val place: BlockPlace,
    override val cursor: HistoryCursor,
    public val action: ActionKind,
    public val entity: UUID,
    public val type: String,
    public val existedBefore: Boolean,
    public val existsAfter: Boolean,
    public val leashedBefore: Boolean = false,
    public val leashedAfter: Boolean = false,
) : HistoryRecord

/**
 * Items moving from one [ItemHolder] to another. One transaction that moved
 * several stacks reads as several flows with the same [cursor].
 *
 * @property item what moved.
 * @property amount how many items.
 * @property from where they were; [ItemHolder.Appeared] when they came out of nowhere.
 * @property to where they went; [ItemHolder.Gone] when they left for good.
 * @property kind what sort of move it was.
 *
 * @since 1.0.x
 */
public data class ItemFlow(
    override val at: Instant,
    override val actor: Actor?,
    override val cause: CauseKind,
    override val rolledBack: Instant?,
    override val place: BlockPlace?,
    override val cursor: HistoryCursor,
    public val item: ItemKind,
    public val amount: Long,
    public val from: ItemHolder,
    public val to: ItemHolder,
    public val kind: FlowKind = FlowKind.MOVE,
) : HistoryRecord

/**
 * Something said, typed or done that moved nothing: a chat line, a join, a death.
 * Never rolled back, so [rolledBack] will be always `null`.
 *
 * @property kind what was done.
 * @property text what was said, typed or noted, or `null` when there is nothing to say.
 * @property entity ID of the entity it was done to, or `null` when there is none.
 * @property name what a [EventKind.CUSTOM] event is called, or `null` for any other.
 *
 * @since 1.0.x
 */
public data class EventRecord(
    override val at: Instant,
    override val actor: Actor?,
    override val cause: CauseKind,
    override val rolledBack: Instant?,
    override val place: BlockPlace?,
    override val cursor: HistoryCursor,
    public val kind: EventKind,
    public val text: String?,
    public val entity: UUID?,
    public val name: NamespacedName? = null,
) : HistoryRecord
