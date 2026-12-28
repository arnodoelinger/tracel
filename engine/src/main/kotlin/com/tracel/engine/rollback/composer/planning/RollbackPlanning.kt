package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.log.lookup.LookupFilter
import com.tracel.engine.model.rollback.CompositeRollbackPlan
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.Planned
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.rollback.composer.history.History
import com.tracel.engine.rollback.composer.history.HistoryReader
import com.tracel.engine.rollback.job.PlanningPart
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.engine.rollback.material.WorldCensus
import com.tracel.engine.rollback.structure.plan.StructurePlanner
import com.tracel.engine.rollback.structure.plan.TilePlanner
import com.tracel.engine.rollback.world.Rules
import com.tracel.engine.rollback.world.World
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay

public const val FULL_FLUSH_SECONDS: Int = 60
private const val FLUSH_ROUND_PAUSE_MILLIS = 50L

/**
 * Turns a filter into everything a rollback would do, and does none of it.
 */
internal class RollbackPlanning(
    private val reader: HistoryReader,
    private val blocks: BlockPlanning,
    private val items: ItemPlanning,
    private val origin: OriginPlanning,
    private val census: WorldCensus,
    private val live: World,
    private val rules: Rules,
) {
    suspend fun plan(
        filter: LookupFilter,
        structure: Boolean,
        material: Boolean,
        beyondHistory: Boolean = false,
    ): Planned = coroutineScope {
        val tracker = RollbackTracker.here()
        val goesBeyond = structure && beyondHistory && origin.reaches(filter)
        tracker?.route(PlanningPart.entries.filter {
            when (it) {
                PlanningPart.CATCHING_UP, PlanningPart.HISTORY -> true
                PlanningPart.BLOCKS -> structure
                PlanningPart.ORIGIN -> goesBeyond
                PlanningPart.ITEMS -> material
            }
        })
        tracker?.enter(PlanningPart.CATCHING_UP)
        val flushed = flushedFully()
        tracker?.enter(PlanningPart.HISTORY)
        val history = reader.read(filter, structure, material)

        // A region tick per entity's region. It needs only the transactions, so it runs while the blocks
        // are planned instead of after them
        val gone = if (material) GoneEntities(census, namedIn(history.txns), this) else null

        val alive = StructurePlanner(rules).planEntities(history.entities, history.risen)
        tracker?.alive = alive.create
        val tiles = tilePlanner(filter, history, alive, tracker)
        tracker?.enter(PlanningPart.BLOCKS)
        val logged = if (structure) blocks.plan(tiles, history) else emptyList()
        tracker?.enter(PlanningPart.ORIGIN)
        val whole = if (structure && beyondHistory) origin.plan(filter, logged, alive.hangingIn) else null
        val beyond = whole?.beyond
        val steps = if (structure) alive.with(whole?.tiles ?: logged) else alive

        val covered = if (structure) CoveredPlaces(Joined.of(steps.create, steps.destroy), live.inFlight()) else null
        tracker?.enter(PlanningPart.ITEMS)
        val moved = if (gone == null) PlannedItems.none else items.plan(
            txns = history.txns,
            keepCargoOn = alive.create.mapNotNullTo(HashSet()) { (it as? StructureStep.SpawnEntity)?.entity },
            structural = structure,
            covered = covered,
            gone = gone,
        )

        val taken = tiles.taken
        for ((seq) in history.entities) taken += seq.raw
        for (txn in history.txns) taken += txn.seq.raw
        val imported = history.imported + tiles.imported
        Planned(
            composite = CompositeRollbackPlan(steps.create, moved.plan, steps.destroy),
            target = moved.target.awayFromAirToAir(steps.emptyToEmpty).awayFromEntitiesGone(steps.bornAndGone),
            roots = moved.roots,
            vanished = moved.vanished,
            witness = moved.witness,
            flushed = flushed,
            placedAndUnreachable = moved.placedAndUnreachable,
            targetTimeMillis = filter.since,
            structural = structure,
            covered = covered,
            imported = imported,
            taken = taken,
            beyond = beyond,
            asItStood = filter.region?.takeIf { structure && imported == 0 && beyond == null && filter.leavesNothingOut() },
        )
    }

    private fun tilePlanner(
        filter: LookupFilter,
        history: History,
        alive: StructurePlanner.Outcome,
        tracker: RollbackTracker?,
    ) = TilePlanner(
        rules = rules,
        hangingIn = alive.hangingIn,
        // A filter that leaves something out leaves out what the world did next, too
        whole = !filter.leavesNothingOut(),
        importedBelow = history.importedBelow,
        region = filter.region,
        partnerOf = rules::partnerOf,
        tracker = tracker,
    )

    private suspend fun flushedFully(): Boolean {
        val deadline = System.currentTimeMillis() + FULL_FLUSH_SECONDS * 1_000L
        while (!live.flushCapture()) {
            if (System.currentTimeMillis() >= deadline) return false
            delay(FLUSH_ROUND_PAUSE_MILLIS.milliseconds)
        }
        return true
    }
}

internal fun LookupFilter.leavesNothingOut(): Boolean {
    val everything = LookupFilter(
        since = since,
        region = region,
        world = region?.world,
        worldCauses = emptySet(),
        limit = limit,
        offset = offset,
    )
    return copy(world = world ?: region?.world, worldCauses = worldCauses.orEmpty()) == everything
}
