package com.tracel.engine.rollback.material

import com.tracel.engine.ledger.compensationOf
import com.tracel.engine.rollback.SharedSink
import com.tracel.engine.rollback.involution.physicalDeltasForUndo
import com.tracel.engine.rollback.plan.physicalDeltas
import com.tracel.model.holder.HolderId
import com.tracel.model.holder.entityUuid
import com.tracel.model.holder.isPseudo
import com.tracel.model.holder.namedByEntity
import com.tracel.model.item.ItemKey
import com.tracel.model.lot.LotId
import com.tracel.model.rollback.ApplyResult
import com.tracel.model.rollback.ENTITY_GONE_AT_PLAN
import com.tracel.model.rollback.EntityCensus
import com.tracel.model.rollback.InvolutionStep
import com.tracel.model.rollback.PreflightResult
import com.tracel.model.rollback.RestorationReport
import com.tracel.model.rollback.RollbackJobId
import com.tracel.model.rollback.RollbackPlan
import com.tracel.model.rollback.RollbackStep
import com.tracel.model.rollback.RollbackTarget
import com.tracel.model.rollback.Spill
import com.tracel.model.rollback.WearEnd
import com.tracel.model.rollback.destinationFor
import com.tracel.model.rollback.firstRefusal
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.rescueAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.UUID
import java.util.logging.Logger

private const val SAMPLED_FAILURES = 3

/**
 * The material half: who gives and who takes, in what order, and what a failure
 * leaves behind. What the game does for one holder is [world]'s.
 *
 * Takes go before gives. What a holder could not give up must not be handed out
 * again elsewhere: that copy is a duplicate, and every rollback and undo after
 * it compounds it.
 */
public class MaterialRestoration(private val world: MaterialWorld) : MaterialHalf, WorldCensus {
    private val logger = Logger.getLogger(MaterialRestoration::class.java.name)

    override suspend fun deltasFor(plan: RollbackPlan, target: RollbackTarget): Map<HolderId, Map<ItemKey, Long>> =
        physicalDeltas(plan, target, world.ledger)

    override fun deltasForUndo(steps: List<InvolutionStep>, noise: Set<LotId>): Map<HolderId, Map<ItemKey, Long>> =
        physicalDeltasForUndo(steps, noise)

    override fun preflight(deltas: Map<HolderId, Map<ItemKey, Long>>): PreflightResult =
        world.preflights.firstRefusal(deltas)

    override suspend fun vanishedEntities(holders: Set<HolderId>): Set<HolderId> = world.vanished(holders)

    override suspend fun locate(deltas: Map<HolderId, Map<ItemKey, Long>>, respawning: Set<UUID>): EntityCensus =
        world.locate(deltas, respawning)

    override suspend fun rewear(plan: RollbackPlan, target: RollbackTarget, job: RollbackJobId, asOf: Long) {
        rewearPlan(plan, target, job, asOf)
    }

    /**
     * Every worn tool [plan] reached, or of those held by [only], back to the damage it had at [asOf].
     */
    public suspend fun rewearPlan(
        plan: RollbackPlan,
        target: RollbackTarget,
        job: RollbackJobId,
        asOf: Long,
        only: Set<HolderId>? = null,
    ) {
        val ends = LinkedHashMap<LotId, WearEnd>()
        val leaving = ArrayList<LotId>()
        world.unit.atomically {
            for (step in plan.steps) {
                when (step) {
                    is RollbackStep.Take -> ends[step.lotId] = WearEnd(
                        history = step.lotId,
                        lot = step.lotId,
                        holder = target.destinationFor(plan, step.lotId),
                        fresh = ends[step.lotId]?.fresh == true,
                    )
                    is RollbackStep.TakeRun -> for (k in 0 until step.size) {
                        val lot = step.lotAt(k)
                        ends[lot] = WearEnd(
                            history = lot,
                            lot = lot,
                            holder = target.destinationFor(plan, lot),
                            fresh = ends[lot]?.fresh == true
                        )
                    }
                    is RollbackStep.Mint, is RollbackStep.Debt -> world.ledger.compensationOf(step.lotId, job)?.let {
                        ends[it] = WearEnd(
                            history = step.lotId,
                            lot = it,
                            holder = target.destinationFor(plan, step.lotId),
                            fresh = true,
                        )
                    }
                    is RollbackStep.Unmake -> {
                        for ((lotId) in step.inputs) ends[lotId] = WearEnd(
                            history = lotId,
                            lot = lotId,
                            holder = step.holder,
                            fresh = true
                        )
                        for ((lotId) in step.outputs) leaving += lotId
                    }
                }
            }
        }
        val wanted = if (only == null) ends.values.toList() else ends.values.filter { it.holder in only }
        world.rewear(wanted, if (only == null) leaving else emptyList(), asOf)
    }

    override suspend fun rewearUndo(steps: List<InvolutionStep>, asOf: Long) {
        val ends = ArrayList<WearEnd>()
        val leaving = ArrayList<LotId>()
        for (step in steps) {
            when (step) {
                is InvolutionStep.Return -> ends += WearEnd(
                    history = step.lotId,
                    lot = step.lotId,
                    holder = step.to,
                    fresh = false
                )
                is InvolutionStep.Remake -> {
                    for ([lotId, _, holder] in step.outputs) ends += WearEnd(
                        history = lotId,
                        lot = lotId,
                        holder = holder,
                        fresh = true
                    )
                    for ((lotId) in step.inputs) leaving += lotId
                }
                is InvolutionStep.Retract -> Unit
            }
        }
        world.rewear(ends, leaving, asOf)
    }

    override suspend fun owed(deltas: Map<HolderId, Map<ItemKey, Long>>): Owed {
        val inside = world.contents(deltas.keys)
        val owed = LinkedHashMap<HolderId, Map<ItemKey, Long>>()
        val unsure = LinkedHashSet<HolderId>()
        for ([holder, moved] in deltas) {
            val held = inside[holder] ?: emptyMap<ItemKey, Long>().takeIf { holder is HolderId.ItemEntity }
            when {
                held != null -> {
                    val booked = world.ledger.totalsAt(holder)
                    owed[holder] = moved.mapValues { [key, delta] ->
                        val lacks = (booked[key]?.raw ?: 0L) - (held[key] ?: 0L)
                        if (delta > 0L) lacks.coerceIn(0L, delta) else lacks.coerceIn(delta, 0L)
                    }
                }
                holder is HolderId.PlacedBlock || holder is HolderId.PlacedEntity || holder.isPseudo() -> Unit
                holder is HolderId.Entity && moved.values.all { it <= 0L } -> Unit
                else -> unsure += holder
            }
        }
        return Owed(owed, unsure)
    }

    override suspend fun undoRestore(
        steps: List<InvolutionStep>,
        job: RollbackJobId,
        noise: Set<LotId>,
        asOf: Long?,
    ): RestorationReport {
        val deltas = physicalDeltasForUndo(steps, noise)

        // Vanished-drop gives wait until the dest is gone
        val later = deltas.filter { [holder, moved] ->
            holder is HolderId.ItemEntity && moved.values.all { it > 0L }
        }
        val now = deltas.filterKeys { it !in later.keys }
        return restore(now, job, asOf = asOf)
    }

    override suspend fun restore(
        deltas: Map<HolderId, Map<ItemKey, Long>>,
        job: RollbackJobId,
        knownGone: Set<HolderId>?,
        census: EntityCensus,
        settled: CompletableDeferred<Set<HolderId>>?,
        asOf: Long?,
    ): RestorationReport {
        // One spill sink across region threads; recorded once at the end
        val sink = SharedSink<Spill>()
        val work = deltas
            .mapValues { [_, itemDeltas] -> itemDeltas.filterValues { it != 0L } }
            .filterValues { it.isNotEmpty() }
        val forms = world.forms(work)

        val unchecked = work.keys.filterTo(HashSet()) { it.namedByEntity() && it !in knownGone.orEmpty() }
        val counted = unchecked.filter { holder -> holder.entityUuid().let { it in census.missing || it in census.at } }
        val censusGone = counted.filterTo(HashSet()) { it.entityUuid() in census.missing }
        val unknown = unchecked - counted.toSet()
        val gone = when {
            unknown.isEmpty() -> knownGone.orEmpty() + censusGone
            else -> buildSet {
                addAll(knownGone.orEmpty())
                addAll(censusGone)
                addAll(this@MaterialRestoration.world.vanished(unknown))
            }
        }

        val run = world.begin(job, asOf, forms, gone, census, sink)

        val takes = LinkedHashMap<HolderId, Map<ItemKey, Long>>()
        val gives = LinkedHashMap<HolderId, Map<ItemKey, Long>>()
        for ([holder, itemDeltas] in work) {
            val out = itemDeltas.filterValues { it < 0L }
            val into = itemDeltas.filterValues { it > 0L }
            if (out.isNotEmpty()) takes[holder] = out
            if (into.isNotEmpty()) gives[holder] = into
        }
        val tookOut = run.fanOut(takes, gone, null)
        val short = shortfallOf(takes, tookOut)
        val unfunded = withholdUnfunded(gives, short)
        val gaveIn = run.fanOut(
            unfunded.funded, gone, settled,
            failedEarly = tookOut.mapNotNullTo(HashSet()) { [holder, result] ->
                holder.takeIf { holder !is HolderId.ItemEntity && result is ApplyResult.Failed }
            },
        )
        val outcomes = tookOut + gaveIn

        val failures = mutableMapOf<HolderId, String>()
        val queued = mutableMapOf<HolderId, String>()
        for ([holder, result] in outcomes) {
            when (result) {
                is ApplyResult.Failed -> failures[holder] = result.reason
                is ApplyResult.Queued -> queued[holder] = result.note
                ApplyResult.Ok -> {}
            }
        }

        for ([holder, cut] in unfunded.withheld) {
            val what = cut.entries.joinToString(", ") { [key, amount] -> "${key.material} x$amount" }
            failures.merge(holder, "$what was not handed out: the matching take could not be made") { a, b -> "$a; $b" }
        }
        if (short.isNotEmpty()) {
            logger.warning(
                "Rollback ${job.raw}: " + short.listed() +
                        " could not be taken, so as much was not handed out." +
                        if (unfunded.unspent.isEmpty()) "" else " " +
                                unfunded.unspent.listed() +
                                " found nothing to hold back, so the world now has a spare.",
            )
        }
        if (failures.isNotEmpty()) {
            logger.warning(
                "Rollback ${job.raw}: ${failures.size} holders were not fully restored. " +
                        "First: ${failures.sampled()}.",
            )
        }

        world.record(sink.all())

        return RestorationReport(failures, queued, sink.size, unfunded.unspent)
    }

    override suspend fun respawnReturnedDrops(
        steps: List<InvolutionStep>,
        job: RollbackJobId,
        hullAt: Map<UUID, HolderId>,
        shortfall: Map<ItemKey, Long>,
    ): RestorationReport {
        val work = LinkedHashMap<HolderId.ItemEntity, MutableMap<ItemKey, Long>>()
        val respawnAt = HashMap<HolderId.ItemEntity, HolderId>()
        for (step in steps) {
            if (step !is InvolutionStep.Return) continue
            val drop = step.to as? HolderId.ItemEntity ?: continue
            val from = when (val origin = step.from) {
                is HolderId.Entity -> hullAt[origin.uuid] ?: origin
                is HolderId.PlacedEntity -> hullAt[origin.uuid] ?: origin
                else -> origin
            }
            respawnAt[drop] = from
            work.getOrPut(drop) { mutableMapOf() }.merge(step.itemKey, step.quantity.raw, Long::plus)
        }
        if (work.isEmpty()) return RestorationReport(emptyMap())
        val unfunded = withholdUnfunded(work.entries.associate { [drop, deltas] -> drop as HolderId to deltas }, shortfall)
        if (unfunded.withheld.isNotEmpty()) {
            logger.warning(
                "Undo ${job.raw}: ${unfunded.withheld.size} vanished drops were put back short. What funded them could not " +
                        "be taken, and respawning them anyway would have duplicated it.",
            )
        }
        val funded = unfunded.funded.entries.associate { [holder, deltas] -> holder as HolderId.ItemEntity to deltas }
        if (funded.isEmpty()) return RestorationReport(emptyMap(), shortfall = unfunded.unspent)
        val sink = SharedSink<Spill>()
        val forms = world.forms(funded.mapKeys { it.key })
        val outcomes = world.respawn(funded, respawnAt, forms, sink)
        val failures = mutableMapOf<HolderId, String>()
        for ([holder, result] in outcomes) {
            if (result is ApplyResult.Failed) failures[holder] = result.reason
        }
        world.record(sink.all())
        if (failures.isNotEmpty()) {
            logger.warning(
                "Undo ${job.raw}: ${failures.size} vanished drops could not be put back on the ground. " +
                        "First: ${failures.sampled()}.",
            )
        }
        return RestorationReport(failures, spilled = sink.size, shortfall = unfunded.unspent)
    }

    private fun Map<ItemKey, Long>.listed(): String =
        entries.joinToString(", ") { [key, amount] -> "$amount ${key.material}" }

    private fun Map<HolderId, String>.sampled(): String =
        entries.take(SAMPLED_FAILURES).joinToString(", ") { "${it.key} (${it.value})" }

    private suspend fun HolderRun.fanOut(
        work: Map<HolderId, Map<ItemKey, Long>>,
        gone: Set<HolderId>,
        settled: CompletableDeferred<Set<HolderId>>?,
        failedEarly: Set<HolderId> = emptySet(),
    ): List<Pair<HolderId, ApplyResult>> {
        val ground = LinkedHashMap<HolderId.ItemEntity, Map<ItemKey, Long>>()
        val cargo = LinkedHashMap<HolderId.Entity, Map<ItemKey, Long>>()
        val rest = LinkedHashMap<HolderId, Map<ItemKey, Long>>()
        for ([holder, nonZero] in work) {
            when (holder) {
                is HolderId.ItemEntity -> ground[holder] = nonZero
                is HolderId.Entity -> cargo[holder] = nonZero
                else -> rest[holder] = nonZero
            }
        }

        return coroutineScope {
            val items = async { if (ground.isEmpty()) emptyList() else ground(ground) }
            val cargoJob = async { if (cargo.isEmpty()) emptyList() else cargo(cargo) }
            val others = rest.entries.groupBy { placeOf(it.key) }.values.map { group ->
                async {
                    inPlace(group) { holder, nonZero ->
                        val taking = nonZero.values.all { it < 0L }
                        if (holder in gone && taking) holder to ENTITY_GONE_AT_PLAN else holder to applyOne(holder, nonZero)
                    }
                }
            }
            val holders = others.awaitAll().flatten() + cargoJob.await()
            settled?.complete(
                holders.mapNotNullTo(HashSet(failedEarly)) { [holder, result] ->
                    holder.takeIf { result is ApplyResult.Failed }
                },
            )
            holders + items.await()
        }
    }

    private suspend fun HolderRun.applyOne(holder: HolderId, deltas: Map<ItemKey, Long>): ApplyResult {
        val ordered = if (deltas.values.any { it < 0L } && deltas.values.any { it > 0L }) {
            deltas.entries.sortedBy { it.value > 0L }.associate { it.toPair() }
        } else {
            deltas
        }
        return rescueAll({ failure -> ApplyResult.Failed(failure.messageOrName()) }) { apply(holder, ordered) }
    }
}
