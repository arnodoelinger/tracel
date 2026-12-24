package com.tracel.engine.model.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.transaction.TxnId
import java.util.*

/**
 * One action the causal closure found necessary to reclaim traced material.
 */
public sealed interface RollbackStep {
    /**
     * A step about [quantity] of one lot.
     */
    public sealed interface OfLot : RollbackStep {
        public val lotId: LotId
        public val quantity: Quantity
    }

    /**
     * Take [quantity] of [lotId], currently sitting at [holder].
     */
    public data class Take(
        override val lotId: LotId,
        override val quantity: Quantity,
        public val holder: HolderId,
    ) : OfLot

    /**
     * Many [Take]s at once: lots that sit together at [holder], untouched since they
     * were traced, each its own root.
     *
     * Same meaning as one [Take] per lot, in [lots] order.
     */
    public class TakeRun(
        public val lots: LongArray,
        public val quantities: LongArray,
        public val holder: HolderId,
    ) : RollbackStep {
        init {
            require(lots.size == quantities.size && lots.isNotEmpty()) { "A run of ${lots.size} lots and ${quantities.size} quantities." }
        }

        public val size: Int get() = lots.size

        /**
         * @return the lot at index [i].
         */
        public fun lotAt(i: Int): LotId = LotId(lots[i])

        /**
         * @return the [Take]s in this run, in [lots] order.
         */
        public fun takes(): List<Take> = List(lots.size) { Take(LotId(lots[it]), Quantity(quantities[it]), holder) }

        override fun equals(other: Any?): Boolean =
            other is TakeRun && holder == other.holder && lots.contentEquals(other.lots) &&
                    quantities.contentEquals(other.quantities)

        override fun hashCode(): Int =
            (holder.hashCode() * 31 + lots.contentHashCode()) * 31 + quantities.contentHashCode()

        override fun toString(): String = "TakeRun(${lots.size} lots at $holder)"
    }

    /**
     * [lotId] was burned; nothing is left to take, so a replacement is minted instead.
     */
    public data class Mint(
        override val lotId: LotId,
        override val quantity: Quantity,
        public val reason: SinkKind
    ) : OfLot

    /**
     * Same as [Mint], but the player who owes it back is offline right now.
     */
    public data class Debt(
        override val lotId: LotId,
        override val quantity: Quantity,
        public val player: UUID
    ) : OfLot

    /**
     * A craft, undone: every living piece of its output is destroyed and every one of its
     * [inputs] — not only the traced one — goes back to [holder], because that is mechanically
     * what reversing a craft means.
     */
    public data class Unmake(
        public val outputs: List<UnmadeOutput>,
        public val inputs: List<LotContribution>,
        public val craftedBy: TxnId,
        public val holder: HolderId,
    ) : RollbackStep
}

/**
 * [quantity] of lot [lotId] that went into a craft.
 */
public data class LotContribution(
    public val lotId: LotId,
    public val quantity: Quantity
)

/**
 * A piece of a craft's output that is destroyed by unmaking it: lot [lotId], at [holder].
 */
public data class UnmadeOutput(
    public val lotId: LotId,

    public val holder: HolderId
)
