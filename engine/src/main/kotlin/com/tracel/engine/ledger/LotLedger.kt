package com.tracel.engine.ledger

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.lot.LotPortion
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.transaction.TxnId

/**
 * Which lots sit where, and what happens when an account is withdrawn from.
 *
 * Items have no identity — ten coins are not ten objects, just a
 * quantity. So "which specific coins did this player just take" isn't a
 * fact anyone can observe, it's a policy that has to be chosen...
 *
 * This ledger chooses [FIFO](https://en.wikipedia.org/wiki/FIFO_and_LIFO_accounting):
 * whichever batch has sat in an account longest is the first one spent.
 * That's the same rule a warehouse uses for stock with no serial
 * numbers — not because it's the only possible answer, but because it's a
 * consistent, deterministic one, which is what makes "where did this item
 * come from" a question with a reproducible answer at all. Thank God I'm in
 * an economic university, otherwise I would look at this and
 * be amazed at what the hell is going on here.
 *
 * A lot keeps its ID wherever it moves. Only taking a part of it makes two new
 * lots, the part taken and the part left behind, each linked to the original
 * by a [LotEdge.Split].
 *
 * It is a [LotRepository] itself. What it adds are the operations that take several
 * steps, each in one unit of work.
 *
 * @see <a href="https://en.wikipedia.org/wiki/FIFO_and_LIFO_accounting">FIFO and LIFO accounting</a>
 */
@RunsOn(ThreadContext.STORAGE)
public class LotLedger(repo: LotRepository) : LotRepository by repo {
    /**
     * Brings [quantity] of [itemKey] into the world at [holder], with no history: a drop,
     * world generation, a rollback mint.
     */
    public suspend fun mint(holder: HolderId, itemKey: ItemKey, quantity: Quantity, txn: TxnId): Lot = atomically {
        val lot = createLot(itemKey, quantity, txn)
        place(holder, lot.id, quantity)
        lot
    }

    /**
     * Moves [quantity] of [itemKey], oldest lots first. A sink is a holder like any other here,
     * so this burns too.
     *
     * @return the portions that moved.
     */
    public suspend fun move(
        from: HolderId,
        to: HolderId,
        itemKey: ItemKey,
        quantity: Quantity,
        txn: TxnId,
    ): List<LotPortion> = atomically {
        val portions = takeFifo(from, itemKey, quantity, txn)
        placeAll(to, portions)
        portions
    }

    /**
     * Takes all that is left of [lotId] out of [holder], whichever place it has in the queue.
     *
     * Throws if it is not there.
     */
    public suspend fun takeLot(holder: HolderId, lotId: LotId): LotPortion = atomically {
        val placed = checkNotNull(placementOf(holder, lotId)) { "Lot $lotId is not currently placed at $holder." }
        remove(holder, lotId)
        LotPortion(lotId, placed.remaining)
    }

    /**
     * Consumes [ingredients] oldest first and creates the lot of [product], linked to every
     * portion it was made of by a [LotEdge.Transform].
     */
    public suspend fun craft(ingredients: List<Ingredient>, product: Product, txn: TxnId): CraftResult = atomically {
        val consumed = ingredients.map { (val holder, val itemKey, val quantity) ->
            takeFifo(
                holder,
                itemKey,
                quantity, txn) }
        val output = mint(product.holder, product.itemKey, product.quantity, txn)
        for ((lotId, quantity) in consumed.flatten()) {
            recordEdge(LotEdge.Transform(output.id, lotId, quantity, txn, product.holder))
        }
        CraftResult(output, consumed)
    }
}
