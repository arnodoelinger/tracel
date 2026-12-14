package com.tracel.engine.ledger

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.SinkKind
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity
import com.tracel.model.lot.Lot
import com.tracel.model.lot.LotEdge
import com.tracel.model.lot.LotId
import com.tracel.model.lot.LotPortion
import com.tracel.model.lot.Product
import com.tracel.model.transaction.TxnId
import com.tracel.platform.common.storage.UnitOfWork

/**
 * The provenance ledger's core: which lots sit where, and what happens when an
 * account is withdrawn from.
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
 * A lot's identity survives it moving between holders: relocating an entire
 * placement keeps the same lot id. Only a partial withdrawal — taking less
 * than an account's oldest batch holds — creates two new lots (the part taken,
 * the part left behind), each linked back to the original by a
 * [LotEdge.Split]. That is the one and only place new lots get created out of
 * an existing one; everything else in this class is bookkeeping around it.
 *
 * Every operation here suspends and runs inside one [UnitOfWork.atomically] —
 * a withdrawal is eight-odd repository calls, and it has no business being
 * eight commits or eight trips to the storage thread.
 *
 * @see <a href="https://en.wikipedia.org/wiki/FIFO_and_LIFO_accounting">FIFO and LIFO accounting</a>
 */
@RunsOn(ThreadContext.STORAGE)
public class LotLedger(internal val repo: LotRepository) : UnitOfWork by repo {
    /**
     * Brings [quantity] of [itemKey] into the world with no history, placed at [holder]: a drop, world generation, a
     * rollback mint.
     *
     * The lot records [txn] as the transaction that created it and has no edge to any other lot.
     */
    public suspend fun mint(holder: HolderId, itemKey: ItemKey, quantity: Quantity, txn: TxnId): Lot = atomically {
        val lot = repo.createLot(itemKey, quantity, txn)
        repo.place(holder, lot.id, quantity)
        lot
    }

    /**
     * Takes [quantity] of [itemKey] out of [holder], oldest lots first, splitting the last one if it holds more than is
     * still needed.
     *
     * Returns the portions taken, which are placed nowhere until the caller [deposit]s them.
     *
     * The balance is checked before anything is touched and a shortfall throws, so a failed withdrawal leaves the
     * account as it was. It used to take whatever it could reach and throw afterwards.
     */
    public suspend fun withdraw(holder: HolderId, itemKey: ItemKey, quantity: Quantity, txn: TxnId): List<LotPortion> =
        atomically {
            val available = repo.totalOf(holder, itemKey)
            check(available >= quantity.raw) {
                "Insufficient balance at $holder for $itemKey: needed ${quantity.raw}, have $available."
            }

            repo.takeFifo(holder, itemKey, quantity, txn)
        }

    /**
     * Takes the whole placement of [lotId] out of [holder], whichever place it has in the queue.
     *
     * A rollback has to take the lot it traced, not whichever sibling happens to be oldest.
     *
     * Throws if the lot is not placed at [holder].
     */
    public suspend fun withdrawExact(holder: HolderId, lotId: LotId): LotPortion = atomically {
        val remaining = repo.placementOf(holder, lotId)?.remaining
            ?: error("Lot $lotId is not currently placed at $holder.")
        repo.remove(holder, lotId)
        LotPortion(lotId, remaining)
    }

    /**
     * Moves [lotId] from [from] to [to] with its whole placement, keeping its place in the queue order. Returns the
     * quantity it held.
     *
     * Throws if the lot is not placed at [from].
     */
    public suspend fun moveExact(from: HolderId, to: HolderId, lotId: LotId): Quantity = atomically {
        repo.rehome(from, to, lotId)
    }

    /**
     * [moveExact] for many lots in one go; a whole pack of them can move as a single operation.
     *
     * @return what each held
     */
    public suspend fun moveExactAll(from: HolderId, to: HolderId, lotIds: List<LotId>): Map<LotId, Quantity> =
        atomically { repo.rehomeAll(from, to, lotIds) }

    /**
     * Places [portions], already taken out of somewhere, at [holder], each as the newest entry of its account.
     *
     * Throws if one of the lots is still placed.
     */
    public suspend fun deposit(holder: HolderId, portions: List<LotPortion>): Unit = atomically {
        repo.placeAll(holder, portions)
    }

    /**
     * [move] into the [HolderId.Sink] for [reason].
     *
     * Sinks are holders like any other here; [census] is what leaves them out of the total.
     */
    public suspend fun burn(
        holder: HolderId,
        itemKey: ItemKey,
        quantity: Quantity,
        reason: SinkKind,
        txn: TxnId
    ): List<LotPortion> = move(holder, HolderId.Sink(reason), itemKey, quantity, txn)

    /**
     * [withdraw] from [from] and [deposit] on [to].
     *
     * @return the portions that moved.
     */
    public suspend fun move(
        from: HolderId,
        to: HolderId,
        itemKey: ItemKey,
        quantity: Quantity,
        txn: TxnId
    ): List<LotPortion> =
        atomically {
            val portions = withdraw(from, itemKey, quantity, txn)
            deposit(to, portions)
            portions
        }

    /**
     * Places a lot that was withdrawn earlier at [holder] again. It keeps its id and gains no history.
     *
     * Throws if the lot is placed anywhere.
     */
    public suspend fun restore(holder: HolderId, lotId: LotId, quantity: Quantity): Unit = atomically {
        repo.currentHolderOf(lotId)?.let { error("Lot $lotId is already placed at $it.") }
        repo.place(holder, lotId, quantity)
    }

    /**
     * Consumes [ingredients] oldest first, creates the output lot for [product] at its holder, and links every consumed
     * portion to it with a [LotEdge.Transform].
     *
     * @return the output and the portions consumed, grouped by ingredient
     */
    public suspend fun craft(ingredients: List<Ingredient>, product: Product, txn: TxnId): CraftResult = atomically {
        val consumed = ingredients.map { withdraw(it.holder, it.itemKey, it.quantity, txn) }
        val outputLot = repo.createLot(product.itemKey, product.quantity, txn)
        repo.place(product.holder, outputLot.id, product.quantity)
        for ((lotId, quantity) in consumed.flatten()) {
            repo.recordEdge(LotEdge.Transform(outputLot.id, lotId, quantity, txn, product.holder))
        }
        CraftResult(outputLot, consumed)
    }

    /**
     * Warms whatever [itemKeyOf] and [quantityOf] read for all of [ids] in one pass, for a store that reads lots
     * lazily.
     */
    public suspend fun prefetchLots(ids: Collection<LotId>): Unit = repo.prefetchLots(ids)

    /**
     * What [lotId] is a lot of.
     */
    public suspend fun itemKeyOf(lotId: LotId): ItemKey = repo.lot(lotId).itemKey

    /**
     * How much [lotId] was created with, not how much of it is left in its placement.
     */
    public suspend fun quantityOf(lotId: LotId): Quantity = repo.lot(lotId).quantity

    /**
     * Where [lotId] is placed right now, or `null` if nowhere.
     */
    public suspend fun currentHolderOf(lotId: LotId): HolderId? = repo.currentHolderOf(lotId)

    /**
     * What [holder] holds of [itemKey], or `null` if nothing.
     */
    public suspend fun totalAt(holder: HolderId, itemKey: ItemKey): Quantity? =
        repo.totalOf(holder, itemKey).takeIf { it > 0 }?.let(::Quantity)

    /**
     * Everything [holder] holds, per item key. Items it holds none of are left out.
     */
    public suspend fun totalsAt(holder: HolderId): Map<ItemKey, Quantity> = buildMap {
        for ([key, total] in repo.totalsAt(holder)) if (total > 0L) put(key, Quantity(total))
    }

    /**
     * Units of [itemKey] on real holders and in escrow, not on a [HolderId.Source] or [HolderId.Sink]: how many exist.
     */
    public suspend fun census(itemKey: ItemKey): Long = repo.census(itemKey)
}
