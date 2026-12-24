package com.tracel.engine.rollback.material.delivery

import com.tracel.engine.rollback.job.RollbackJobs
import com.tracel.engine.rollback.material.MaterialRestoration
import com.tracel.model.holder.HolderId
import com.tracel.model.item.ItemKey
import com.tracel.platform.common.failure.attempt
import com.tracel.platform.common.failure.failed
import com.tracel.platform.common.storage.UnitOfWork
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * The queue of what players are owed: claimed before the inventory is touched,
 * so a failed write can put it back instead of losing the claim.
 */
public class DeliveryQueue(
    private val unit: UnitOfWork,
    private val deliveries: PendingDeliveries,
    private val wear: PendingWear,
    private val jobs: RollbackJobs,
    private val material: MaterialRestoration,
    private val wears: (ItemKey) -> Boolean,
) {
    private val logger = Logger.getLogger(DeliveryQueue::class.java.name)

    /**
     * Takes everything queued for [player] off the queue.
     */
    public suspend fun claim(player: UUID): ClaimedDeliveries {
        val [claimed, worn] = unit.atomically { deliveries.claimFor(player) to wear.claimFor(player) }
        return ClaimedDeliveries(claimed, worn)
    }

    /**
     * Puts a claim back on the queue, each entry under the job that owed it
     * and the inventory it was owed to.
     */
    public suspend fun requeue(player: UUID, items: ClaimedDeliveries) {
        val now = System.currentTimeMillis()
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
                logger.failed(
                    "Queued material for $player was claimed, but could not be queued again",
                    it,
                    level = Level.SEVERE,
                )
            }
        }
    }

    /**
     * Tools [player] was handed take the damage they had when the job that owed them ran.
     */
    public suspend fun rewearDelivered(player: UUID, name: String, items: ClaimedDeliveries) {
        val gained = items.owed.filterTo(HashSet()) { it.delta > 0L }.mapTo(HashSet()) { (val itemKey, val stash) -> itemKey to stash }
        val claimed = items.claimed.filter { (val itemKey, val stash) -> (itemKey to stash) in gained }
        if (claimed.none { (val itemKey, val delta) -> delta > 0L && wears(itemKey) }) return
        val mine = setOf(HolderId.Player(player), HolderId.PlayerStash(player))
        for (job in claimed.mapTo(LinkedHashSet()) { it.job }) {
            (val plan, val target, val targetTimeMillis) = attempt { unit.atomically { jobs.find(job) } }.getOrNull() ?: continue
            val asOf = targetTimeMillis ?: continue
            attempt { material.rewearHeldBy(mine, plan, target, job, asOf) }
                .onFailure {
                    logger.failed(
                        "Tools delivered to $name kept their damage as it was",
                        it,
                        level = Level.FINE,
                    )
                }
        }
    }
}
