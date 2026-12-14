package com.tracel.engine.rollback.material

import com.tracel.engine.ledger.PendingDelivery
import com.tracel.engine.ledger.PendingDeliveryRepository
import com.tracel.engine.ledger.PendingWear
import com.tracel.engine.rollback.job.record.RollbackJobRepository
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.platform.failure.attempt
import com.tracel.platform.failure.messageOrName
import com.tracel.platform.storage.UnitOfWork
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * What was queued for one player while they were away, claimed: [claimed] as it stood,
 * [owed] netted per item and inventory, [wear] the damage their tools had.
 */
public class Claimed(
    public val claimed: List<PendingDelivery>,
    public val wear: Map<ItemKey, List<ByteArray>>,
) {
    public val owed: List<PendingDelivery> = claimed.groupBy { (val itemKey, val stash) -> itemKey to stash }
        .map { [_, entries] -> entries.first().copy(delta = entries.sumOf { it.delta }) }
        .filter { it.delta != 0L }
}

/**
 * The queue of what players are owed: claimed before the inventory is touched,
 * so a failed write can put it back instead of losing the claim.
 */
public class DeliveryQueue(
    private val unit: UnitOfWork,
    private val deliveries: PendingDeliveryRepository,
    private val wear: PendingWear,
    private val jobs: RollbackJobRepository,
    private val material: MaterialRestoration,
    private val wears: (ItemKey) -> Boolean,
) {
    private val logger = Logger.getLogger(DeliveryQueue::class.java.name)

    /**
     * Takes everything queued for [player] off the queue.
     */
    public suspend fun claim(player: UUID): Claimed {
        val [claimed, worn] = unit.atomically { deliveries.claimFor(player) to wear.claimFor(player) }
        return Claimed(claimed, worn)
    }

    /**
     * Puts a claim back on the queue, each entry under the job that owed it
     * and the inventory it was owed to.
     */
    public suspend fun requeue(player: UUID, items: Claimed) {
        val now = System.currentTimeMillis()
        // Claimed is off the books already: a cancel here would lose it
        withContext(NonCancellable) {
            attempt {
                unit.atomically {
                    wear.keepAll(player, items.wear)
                    for ([owed, entries] in items.claimed.groupBy { (val job, val stash) -> job to stash }) {
                        val deltas = LinkedHashMap<ItemKey, Long>()
                        for ([_, itemKey, delta] in entries) deltas.merge(itemKey, delta, Long::plus)
                        deliveries.enqueueAll(player, deltas, owed.first, now, owed.second)
                    }
                }
            }.onFailure {
                logger.log(
                    Level.SEVERE,
                    "Queued material for $player was claimed, but could not be queued again (${it.messageOrName()}).",
                    it,
                )
            }
        }
    }

    /**
     * Tools [player] was handed take the damage they had when the job that owed them ran.
     */
    public suspend fun rewearDelivered(player: UUID, name: String, items: Claimed) {
        val gained = items.owed.filterTo(HashSet()) { it.delta > 0L }.mapTo(HashSet()) { (val itemKey, val stash) -> itemKey to stash }
        val claimed = items.claimed.filter { (val itemKey, val stash) -> (itemKey to stash) in gained }
        if (claimed.none { (val itemKey, val delta) -> delta > 0L && wears(itemKey) }) return
        val mine = setOf(HolderId.Player(player), HolderId.PlayerStash(player))
        for (job in claimed.mapTo(LinkedHashSet()) { it.job }) {
            (val plan, val target, val targetTimeMillis) = attempt { unit.atomically { jobs.find(job) } }.getOrNull() ?: continue
            val asOf = targetTimeMillis ?: continue
            attempt { material.rewearPlan(plan, target, job, asOf, only = mine) }
                .onFailure {
                    logger.log(Level.FINE, "Tools delivered to $name kept their damage as it was (${it.messageOrName()}).", it)
                }
        }
    }
}
