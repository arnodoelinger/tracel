package com.tracel.engine.rollback.material

import com.tracel.engine.common.io.Trouble
import com.tracel.engine.model.holder.plain
import com.tracel.engine.common.io.report
import com.tracel.engine.common.io.attempt
import com.tracel.engine.common.io.MOST_NAMED
import com.tracel.engine.common.io.messageOrName
import com.tracel.engine.common.io.rescueAll
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.entityUuid
import com.tracel.engine.model.holder.isPseudo
import com.tracel.engine.model.holder.namedByEntity
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.*
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.engine.rollback.material.deltas.*
import com.tracel.engine.rollback.material.delivery.Round
import com.tracel.engine.rollback.material.wear.toolsOf
import com.tracel.engine.rollback.world.SharedSink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.util.*
import java.util.logging.Logger

private val COUNTED = Regex("([A-Z][A-Z0-9_]*) x(\\d+)")

/**
 * The material half: who gives and who takes, in what order, and what a failure
 * leaves behind. What the game does for one holder is [world]'s.
 *
 * Takes go before gives. What a holder could not give up must not be handed out
 * again elsewhere: that copy is a duplicate, and every rollback and undo after
 * it compounds it.
 */
public class MaterialRestoration(private val world: MaterialWorld) : Materials, WorldCensus {
    private val logger = Logger.getLogger(MaterialRestoration::class.java.name)

    override suspend fun deltasFor(plan: RollbackPlan, target: RollbackTarget): Deltas =
        physicalDeltas(plan, target, world.ledger)

    override fun deltasForUndo(steps: List<UndoStep>, noise: Set<LotId>): Deltas =
        physicalDeltasForUndo(steps, noise)

    override fun preflight(deltas: Deltas): PreflightResult = world.preflights.firstRefusal(deltas)

    override suspend fun vanishedEntities(holders: Set<HolderId>): Set<HolderId> = world.vanished(holders)

    override suspend fun locate(deltas: Deltas, respawning: Set<UUID>): EntityCensus = world.locate(deltas, respawning)

    override suspend fun rewear(plan: RollbackPlan, target: RollbackTarget, job: RollbackJobId, asOf: Long) {
        val tools = world.unit.atomically { world.ledger.toolsOf(plan, target, job) }
        world.rewear(tools.ends, tools.leaving, asOf)
    }

    /**
     * [rewear], but only the tools [holders] have.
     */
    public suspend fun rewearHeldBy(
        holders: Set<HolderId>,
        plan: RollbackPlan,
        target: RollbackTarget,
        job: RollbackJobId,
        asOf: Long,
    ) {
        val tools = world.unit.atomically { world.ledger.toolsOf(plan, target, job) }
        world.rewear(tools.ends.filter { it.holder in holders }, emptyList(), asOf)
    }

    override suspend fun rewearUndo(steps: List<UndoStep>, asOf: Long) {
        val tools = toolsOf(steps)
        world.rewear(tools.ends, tools.leaving, asOf)
    }

    override suspend fun owed(deltas: Deltas, job: RollbackJobId, undo: Boolean): Owed {
        val inside = world.contents(deltas.keys)
        val owed = LinkedHashMap<HolderId, Map<ItemKey, Long>>()
        val unsure = LinkedHashSet<HolderId>()
        for ([holder, moved] in deltas) {
            val held = inside[holder] ?: emptyMap<ItemKey, Long>().takeIf { holder is HolderId.ItemEntity }
            when {
                holder is HolderId.Player ->
                    if (!owedTo(holder, holder.uuid, moved, job, undo, owed)) unsure += holder
                holder is HolderId.PlayerStash ->
                    if (!owedTo(holder, holder.uuid, moved, job, undo, owed)) unsure += holder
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

    // False if a crash caught them half served, and nobody can tell which half
    private suspend fun owedTo(
        holder: HolderId,
        player: UUID,
        moved: Map<ItemKey, Long>,
        job: RollbackJobId,
        undo: Boolean,
        owed: MutableMap<HolderId, Map<ItemKey, Long>>,
    ): Boolean {
        var sure = true
        for ([gives, part] in moved.entries.groupBy({ it.value > 0L }, { it.toPair() })) {
            val before = world.handouts.find(Round(job, undo, gives), holder)
            when {
                before == null || !before.done && world.savedBefore(player, before.atMillis) ->
                    owed[holder] = owed[holder].orEmpty() + part
                !before.done -> sure = false
            }
        }
        return sure
    }

    override suspend fun undoRestore(
        steps: List<UndoStep>,
        job: RollbackJobId,
        noise: Set<LotId>,
        asOf: Long?,
    ): RestorationReport {
        // Drops that only get something wait until what stands there now is gone
        val now = physicalDeltasForUndo(steps, noise).filterNot { [holder, moved] ->
            holder is HolderId.ItemEntity && moved.values.all { it > 0L }
        }
        return restore(now, job, asOf = asOf, undo = true)
    }

    override suspend fun restore(
        deltas: Deltas,
        job: RollbackJobId,
        knownGone: Set<HolderId>?,
        census: EntityCensus,
        settled: CompletableDeferred<Set<HolderId>>?,
        asOf: Long?,
        undo: Boolean,
    ): RestorationReport {
        val work = deltas.only { it != 0L }
        val gone = goneAmong(work.keys, knownGone.orEmpty(), census)

        // One spill sink across region threads; recorded once at the end
        val sink = SharedSink<Spill>()
        val run = world.begin(job, undo, asOf, world.forms(work), gone, census, sink)

        val takes = work.only { it < 0L }
        val taken = run.move(takes, gone)
        val short = shortfallOf(takes, taken)
        val unfunded = withholdUnfunded(work.only { it > 0L }, short)
        val given = run.move(
            unfunded.funded, gone, settled,
            failedEarly = taken.failures().keys.filterTo(HashSet()) { it !is HolderId.ItemEntity },
        )
        world.record(sink.all())

        val failures = (taken + given).failures()
        for ([holder, cut] in unfunded.withheld) {
            val what = cut.entries.joinToString(", ") { [key, amount] -> "${key.material} x$amount" }
            failures.merge(holder, "$what was not handed out: the matching take could not be made") { a, b -> "$a; $b" }
        }
        if (short.isNotEmpty() || failures.isNotEmpty()) {
            val run = "${if (undo) "undo of rollback" else "rollback"} #${job.raw}"
            val all = takes.values.sumOf { moved -> -moved.values.sum() }
            logger.report(
                if (short.isEmpty()) Trouble.ITEMS_MISPLACED else Trouble.ITEMS_LOST,
                if (short.isEmpty()) "$run left ${failures.size} places unfinished."
                else "$run failed to recover ${short.values.sum()} of $all items.",
                "Missing" to short.listed().ifEmpty { null },
                "Where" to placesOf(failures),
                "Outcome" to when {
                    short.isEmpty() -> null
                    unfunded.unspent.isEmpty() -> "nothing was duplicated, as much was held back elsewhere"
                    else -> "the world now has a spare: ${unfunded.unspent.listed().joinToString(", ")}"
                },
                "Run by" to RollbackTracker.here()?.by,
            )
        }
        return RestorationReport(failures, (taken + given).queued(), sink.size, unfunded.unspent)
    }

    override suspend fun respawnReturnedDrops(
        steps: List<UndoStep>,
        job: RollbackJobId,
        hullAt: Map<UUID, HolderId>,
        shortfall: Map<ItemKey, Long>,
    ): RestorationReport {
        val drops = LinkedHashMap<HolderId, MutableMap<ItemKey, Long>>()
        val respawnAt = HashMap<HolderId.ItemEntity, HolderId>()
        for (step in steps) {
            val drop = (step as? UndoStep.Return)?.to as? HolderId.ItemEntity ?: continue
            respawnAt[drop] = when (val origin = step.from) {
                is HolderId.Entity -> hullAt[origin.uuid] ?: origin
                is HolderId.PlacedEntity -> hullAt[origin.uuid] ?: origin
                else -> origin
            }
            drops.addDelta(drop, step.itemKey, step.quantity.raw)
        }
        if (drops.isEmpty()) return RestorationReport(emptyMap())

        val unfunded = withholdUnfunded(drops, shortfall)
        if (unfunded.withheld.isNotEmpty()) logger.report(
            Trouble.ITEMS_LOST,
            "undo of rollback #${job.raw} put ${unfunded.withheld.size} drops back short.",
            "Reason" to "what they are made of could not be taken back",
            "Outcome" to "nothing was duplicated",
            "Run by" to RollbackTracker.here()?.by,
        )
        if (unfunded.funded.isEmpty()) return RestorationReport(emptyMap(), shortfall = unfunded.unspent)

        val sink = SharedSink<Spill>()
        val failures = world.respawn(
            job = job,
            drops = unfunded.funded.heldBy<HolderId.ItemEntity>(),
            respawnAt = respawnAt,
            forms = world.forms(unfunded.funded),
            sink = sink,
        ).counted().failures()
        world.record(sink.all())
        if (failures.isNotEmpty()) logger.report(
            Trouble.ITEMS_LOST,
            "undo of rollback #${job.raw} could not put ${failures.size} drops back on the ground.",
            "Where" to placesOf(failures),
            "Run by" to RollbackTracker.here()?.by,
        )
        return RestorationReport(failures, spilled = sink.size, shortfall = unfunded.unspent)
    }

    private suspend fun goneAmong(holders: Set<HolderId>, known: Set<HolderId>, census: EntityCensus): Set<HolderId> {
        val gone = HashSet(known)
        val unknown = HashSet<HolderId>()
        for (holder in holders) {
            if (!holder.namedByEntity() || holder in known) continue
            when (holder.entityUuid()) {
                in census.missing -> gone += holder
                in census.at -> Unit
                else -> unknown += holder
            }
        }
        if (unknown.isNotEmpty()) gone += world.vanished(unknown)
        return gone
    }

    private suspend fun HolderRun.move(
        work: Deltas,
        gone: Set<HolderId>,
        settled: CompletableDeferred<Set<HolderId>>? = null,
        failedEarly: Set<HolderId> = emptySet(),
    ): List<Pair<HolderId, ApplyResult>> = coroutineScope {
        val drops = work.heldBy<HolderId.ItemEntity>()
        val hulls = work.heldBy<HolderId.Entity>()
        val rest = work.entries.filter { (it.key !is HolderId.ItemEntity) && it.key !is HolderId.Entity }

        val ground = async { if (drops.isEmpty()) emptyList() else ground(drops).counted() }
        val cargo = async { if (hulls.isEmpty()) emptyList() else cargo(hulls).counted() }
        val others = rest.groupBy { placeOf(it.key) }.values.map { group ->
            async {
                inPlace(group) { holder, moved ->
                    (holder to moveOne(holder, moved, gone)).also { RollbackTracker.here()?.advance(1) }
                }
            }
        }
        val holders = others.awaitAll().flatten() + cargo.await()
        settled?.complete(failedEarly + holders.failures().keys)
        holders + ground.await()
    }

    private suspend fun HolderRun.moveOne(holder: HolderId, moved: Map<ItemKey, Long>, gone: Set<HolderId>): ApplyResult {
        if (holder in gone && moved.values.all { it < 0L }) return ENTITY_GONE_AT_PLAN
        return rescueAll({ failure -> ApplyResult.Failed(failure.messageOrName()) }) { apply(holder, moved) }
    }

    private suspend fun placesOf(failures: Map<HolderId, String>): List<String>? {
        if (failures.isEmpty()) return null
        val names = attempt { world.named(failures.keys.take(MOST_NAMED)) }.getOrDefault(emptyMap())
        return failures.map { [holder, why] -> "${names[holder] ?: holder.plain()}: ${why.readable()}" }
    }
}

private suspend fun List<Pair<HolderId, ApplyResult>>.counted(): List<Pair<HolderId, ApplyResult>> =
    also { RollbackTracker.here()?.advance(size) }

private fun List<Pair<HolderId, ApplyResult>>.failures(): MutableMap<HolderId, String> {
    val out = LinkedHashMap<HolderId, String>()
    for ([holder, result] in this) if (result is ApplyResult.Failed) out[holder] = result.reason
    return out
}

private fun List<Pair<HolderId, ApplyResult>>.queued(): Map<HolderId, String> {
    val out = LinkedHashMap<HolderId, String>()
    for ([holder, result] in this) if (result is ApplyResult.Queued) out[holder] = result.note
    return out
}

private fun String.readable(): String =
    COUNTED.replace(this) { "${it.groupValues[2]} ${it.groupValues[1].lowercase()}" }

private fun Map<ItemKey, Long>.listed(): List<String> =
    entries.sortedByDescending { it.value }.map { [key, amount] -> "$amount ${key.material.lowercase()}" }
