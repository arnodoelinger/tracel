package com.tracel.engine.rollback.involution

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.isPseudo
import com.tracel.model.item.ItemKey
import com.tracel.model.item.Quantity
import com.tracel.model.lot.LotEdge
import com.tracel.model.lot.LotId
import com.tracel.model.lot.Product
import com.tracel.model.rollback.InvolutionStep
import com.tracel.model.rollback.RemakeInput
import com.tracel.model.rollback.RemakeOutput
import com.tracel.model.rollback.RollbackJobRecord
import com.tracel.model.rollback.RollbackStep
import com.tracel.model.rollback.destinationFor

/**
 * Builds the [InvolutionStep]s that reverse an already-applied [RollbackJobRecord], in the
 * opposite order it was applied: [RollbackJobRecord.plan]'s [RollbackStep.Unmake]s always run
 * before the steps that depend on their output existing again, so undoing has to put the
 * give-backs and burns first and re-craft last.
 */
@RunsOn(ThreadContext.ASYNC)
public class InvolutionPlanner(private val repo: LotRepository) {
    /**
     * A holder that vanished since needs nothing special: its lots burned when it did,
     * so nothing is payable off it.
     */
    public suspend fun plan(job: RollbackJobRecord, resuming: Boolean = false): List<InvolutionStep> = repo.reading {
        val books = Books(repo, byLot = !resuming)
        val steps = job.plan.steps.flatMap { if (it is RollbackStep.TakeRun) it.takes() else listOf(it) }
        steps.asReversed().mapNotNull { step ->
            val delivered = when (step) {
                is RollbackStep.TakeRun -> error("Runs were expanded above.")
                is RollbackStep.OfLot -> job.target.destinationFor(job.plan, step.lotId)

                // An unmake never delivered anywhere; the holder in the step is where it happened
                is RollbackStep.Unmake -> step.holder
            }
            stepFor(books, job, step, delivered)
        }
    }

    /**
     * Only reverse what is still sitting at [restoreTo]. A dest that has since been emptied
     * (drained by a machine, vanished drop credited to a `PlacedBlock`, entity gone) is not
     * a reason to abort the whole undo — take what is there, skip the rest.
     */
    private suspend fun stepFor(
        books: Books,
        job: RollbackJobRecord,
        step: RollbackStep,
        restoreTo: HolderId
    ): InvolutionStep? = when (step) {
        is RollbackStep.TakeRun -> error("Runs are expanded before they get here.")
        is RollbackStep.Take -> {
            val itemKey = repo.lot(step.lotId).itemKey
            books.payable(restoreTo, itemKey, step.quantity, step.lotId)?.let { qty ->
                books.debit(restoreTo, itemKey, qty.raw)
                books.tookFrom(restoreTo, step.lotId, qty.raw)
                books.credit(step.holder, itemKey, qty.raw)
                InvolutionStep.Return(itemKey, qty, restoreTo, step.holder, step.lotId)
            }
        }

        is RollbackStep.Mint, is RollbackStep.Debt -> retract(
            books = books,
            job = job,
            originalLot = step.lotId,
            quantity = step.quantity,
            restoreTo = restoreTo,
        )

        is RollbackStep.Unmake -> {
            val wanted = LinkedHashMap<ItemKey, Long>()
            for ((lotId, quantity) in step.inputs) wanted.merge(repo.lot(lotId).itemKey, quantity.raw, Long::plus)

            if (wanted.any { [itemKey, amount] -> books.available(step.holder, itemKey) < amount }) {
                null
            } else {
                val outputs = step.outputs.map { (val lotId, val holder) ->
                    RemakeOutput(
                        lotId, repo.lot(lotId).quantity,
                        holder
                    ) }
                val first = repo.lot(outputs.first().lotId)
                val whole = Quantity(outputs.sumOf { it.quantity.raw })
                for ([itemKey, amount] in wanted) books.debit(step.holder, itemKey, amount)
                books.credit(step.holder, first.itemKey, whole.raw)
                InvolutionStep.Remake(
                    outputs,
                    Product(step.holder, first.itemKey, whole),
                    step.inputs.map { (val lotId, val quantity) -> RemakeInput(lotId, repo.lot(lotId).itemKey, quantity) },
                )
            }
        }
    }

    /**
     * Undoing a compensation, with the lot the compensation actually minted.
     */
    private suspend fun retract(
        books: Books,
        job: RollbackJobRecord,
        originalLot: LotId,
        quantity: Quantity,
        restoreTo: HolderId,
    ): InvolutionStep? {
        val itemKey = repo.lot(originalLot).itemKey
        val minted = repo.findCompensateEdge(originalLot, job.id)?.child
        val qty = books.payable(restoreTo, itemKey, quantity, minted) ?: return null
        books.debit(restoreTo, itemKey, qty.raw)
        books.tookFrom(restoreTo, minted, qty.raw)
        return InvolutionStep.Retract(itemKey, qty, restoreTo, originalLot, minted)
    }
}

private class Books(private val repo: LotRepository, private val byLot: Boolean) {
    private val actual = HashMap<Pair<HolderId, ItemKey>, Long>()
    private val incoming = HashMap<Pair<HolderId, ItemKey>, Long>()
    private val taken = HashMap<Pair<HolderId, LotId>, Long>()

    /**
     * @return the available quantity of the given item key at the given holder.
     */
    suspend fun available(holder: HolderId, itemKey: ItemKey): Long {
        val account = holder to itemKey
        val have = actual.getOrPut(account) { repo.totalOf(holder, itemKey) }
        return have + (incoming[account] ?: 0L)
    }

    /**
     * Credit the given holder with the given quantity of the given item key.
     */
    fun credit(holder: HolderId, itemKey: ItemKey, amount: Long) {
        incoming.merge(holder to itemKey, amount, Long::plus)
    }

    /**
     * Debit the given holder with the given quantity of the given item key.
     */
    fun tookFrom(holder: HolderId, lot: LotId?, amount: Long) {
        if (lot != null) taken.merge(holder to lot, amount, Long::plus)
    }

    /**
     * Debit the given holder with the given quantity of the given item key.
     *
     * @return the quantity that was actually debited, or `null` if the holder does not have enough/
     */
    fun debit(holder: HolderId, itemKey: ItemKey, amount: Long) {
        if (byLot) incoming.merge(holder to itemKey, -amount, Long::plus)
    }

    /**
     * Credit the given holder with the given quantity of the given item key.
     *
     * @return the quantity that was actually credited, or `null` if the holder already has enough/
     */
    suspend fun payable(holder: HolderId, itemKey: ItemKey, wanted: Quantity, lot: LotId?): Quantity? {
        val have = if (holder.isPseudo()) {
            lot?.let { repo.placementOf(holder, it)?.remaining?.raw } ?: 0L
        } else {
            val held = if (byLot) lot?.let { heldOf(holder, it) } else null
            if (held == null) available(holder, itemKey) else minOf(available(holder, itemKey), held)
        }
        if (have <= 0L) return null
        return if (have >= wanted.raw) wanted else Quantity(have)
    }

    private suspend fun heldOf(holder: HolderId, lot: LotId): Long {
        var sum = 0L
        val frontier = ArrayDeque(listOf(lot))
        val seen = HashSet<LotId>()
        while (frontier.isNotEmpty()) {
            val id = frontier.removeFirst()
            if (!seen.add(id)) continue
            val placed = repo.placementOf(holder, id)?.remaining?.raw
            if (placed != null) sum += placed
            else for (edge in repo.edgesFrom(id)) if (edge is LotEdge.Split) frontier += edge.child
        }
        return sum - (taken[holder to lot] ?: 0L)
    }
}
