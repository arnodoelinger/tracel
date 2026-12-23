package com.tracel.engine.rollback.structure

import com.tracel.engine.rollback.SharedSink
import com.tracel.engine.rollback.structure.space.groupByTile
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PreflightResult
import com.tracel.model.rollback.SkippedStep
import com.tracel.model.rollback.StructurePass
import com.tracel.model.rollback.StructureReport
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.eachBlock
import com.tracel.model.rollback.loose
import com.tracel.model.rollback.packed
import com.tracel.model.world.BlockPos
import com.tracel.model.world.LookupRegion
import com.tracel.model.world.WorldId
import com.tracel.platform.common.collection.CellSet
import com.tracel.platform.common.failure.Chore
import com.tracel.platform.common.failure.messageOrName
import com.tracel.platform.common.failure.orLog
import com.tracel.platform.common.failure.rescueAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicReferenceArray
import java.util.logging.Level
import java.util.logging.Logger

private const val MAX_REDISPATCH = 3

public const val NOTHING_TO_HANG_ON: String = "nothing is left for it to hang on"

/**
 * The structural half: groups by place, all dispatched at once, claimed once,
 * the places kept loaded until the last write. What the game does inside a place
 * is [world]'s.
 *
 * Physics off on writes, fluids held still until the job is done, then woken.
 *
 * Standalone first.
 */
public class StructureRestoration<P : Any>(private val world: StructureWorld<P>) : StructureHalf {
    private val logger = Logger.getLogger(StructureRestoration::class.java.name)

    override fun preflight(steps: List<StructureStep>): PreflightResult = world.preflight(steps)

    override suspend fun restore(steps: List<StructureStep>, pass: StructurePass): StructureReport {
        if (steps.isEmpty()) return StructureReport.empty

        for (tile in steps.packed()) tile.shapes.forEach(world::warm)
        steps.loose().eachBlock { _, _, _, _, target, expected ->
            world.warm(target)
            world.warm(expected)
        }

        val first = dispatch(steps, pass)

        val unsupported = first.flatMap { it.skipped }.filter { it.reason == NOTHING_TO_HANG_ON }.mapTo(HashSet()) { it.at }
        val retry =
            if (unsupported.isEmpty()) emptyList() else steps.filter { it is StructureStep.SetBlock && it.at in unsupported }
        val reports = if (retry.isEmpty()) first else {
            first.map { report -> report.copy(skipped = report.skipped.filterNot { it.reason == NOTHING_TO_HANG_ON }) } +
                    dispatch(retry, pass)
        }

        val applied = Joined.of(reports.map { it.applied })
        world.rescue(applied)

        return StructureReport(applied, reports.flatMap { it.skipped }, reports.sumOf { it.overwritten })
    }

    override suspend fun rehearse(steps: List<StructureStep>) {
        for (group in groupByTile(steps) { world.anchorOf(it) }) {
            val hold = world.hold(world.anchorOf(group.first()))
            try {
                withContext(Dispatchers.Default) { world.prepare(group) }
            } finally {
                hold?.release()
            }
        }
    }

    override suspend fun <T> holdingFluids(
        steps: List<StructureStep>,
        work: suspend (Map<WorldId, CellSet>) -> T,
    ): T =
        world.fluidFreeze.holding(steps, world::wake, work)

    override suspend fun <T> holdingArea(region: LookupRegion?, work: suspend () -> T): T =
        world.fluidFreeze.holdingArea(region, world::wake, work)

    override suspend fun letGoOfArea() {
        world.fluidFreeze.letGoOfArea()
    }

    override suspend fun settleFluids(
        written: List<StructureStep>,
        asItStood: LookupRegion?,
        cells: Map<WorldId, CellSet>?,
    ) {
        world.settle(written, asItStood, cells)
    }

    override suspend fun wakeRedstone(positions: Sequence<BlockPos>) {
        world.wakeRedstone(positions)
    }

    private suspend fun dispatch(steps: List<StructureStep>, pass: StructurePass, round: Int = 0): List<StructureReport> {
        val groups = groupByTile(steps) { world.anchorOf(it) }

        // Not a lock
        val claimed = AtomicIntegerArray(groups.size)

        // A group is only taken once its place is loaded: a thread that claimed a group whose load was still on its
        // way loaded it itself, synchronously, and the tick waited for it
        val ready = AtomicIntegerArray(groups.size)

        val prepared = AtomicReferenceArray<P>(groups.size)

        // Holds keep a loaded place from unloading again before its group is written
        val holds = ConcurrentLinkedQueue<ChunkHold>()

        // Steps whose place changed hands while a slow group waited for its next tick
        val deferred = SharedSink<StructureStep>()

        val reports = try {
            coroutineScope {
                groups.indices.map { index ->
                    async(Dispatchers.Default) {
                        val anchor = world.anchorOf(groups[index].first())
                        // A group is one place. Loaded off the writing thread, all of them at once, before the hop
                        world.hold(anchor)?.let { holds += it }
                        try {
                            prepared.set(index, world.prepare(groups[index]))
                        } catch (failure: Exception) {
                            return@async lost(groups[index], failure)
                        }
                        ready.set(index, 1)
                        world.onRegion(anchor) {
                            writeGroup(
                                index = index,
                                groups = groups,
                                prepared = prepared,
                                claimed = claimed,
                                ready = ready,
                                pass = pass,
                                deferred = deferred,
                            )
                        }
                    }
                }.awaitAll()
            }
        } finally {
            for (hold in holds) runCatching { hold.release() }.orLog(StructureChore.RELEASE_HOLD)
        }

        val again = deferred.all()
        return when {
            again.isEmpty() -> reports
            round >= MAX_REDISPATCH -> reports + again.map {
                StructureReport(emptyList(), listOf(SkippedStep(it.at, "the region changed hands while this was restoring")))
            }

            else -> reports + dispatch(again, pass, round + 1)
        }
    }

    private suspend fun writeGroup(
        index: Int,
        groups: List<List<StructureStep>>,
        prepared: AtomicReferenceArray<P>,
        claimed: AtomicIntegerArray,
        ready: AtomicIntegerArray,
        pass: StructurePass,
        deferred: SharedSink<StructureStep>,
    ): StructureReport {
        val anchor = world.anchorOf(groups[index].first())
        if (!world.isLoaded(anchor.world)) {
            return StructureReport(emptyList(), groups[index].map { SkippedStep(it.at, "world is not loaded") })
        }
        val mine = world.claim(index, groups, claimed, ready)
        return rescueAll({ failure -> lost(mine.flatMap { groups[it] }, failure) }) {
            if (mine.isEmpty()) return@rescueAll StructureReport.empty
            val ours = mine.map { prepared.getAndSet(it, null) }
            world.write(world.anchorOf(groups[mine[0]].first()), ours, pass, deferred)
                ?: StructureReport(emptyList(), mine.flatMap { groups[it] }.map { SkippedStep(it.at, "world is not loaded") })
        }
    }

    private fun lost(steps: List<StructureStep>, failure: Throwable): StructureReport {
        logger.log(
            Level.WARNING,
            "Structure group failed (${failure.messageOrName()}). Its steps are reported as skipped.",
            failure,
        )
        val why = "restore failed here: ${failure.messageOrName()}"
        return StructureReport(emptyList(), steps.map { SkippedStep(it.at, why) })
    }
}

internal enum class StructureChore(override val what: String, override val level: Level) : Chore {
    RELEASE_HOLD("release a hold", Level.WARNING),
}
