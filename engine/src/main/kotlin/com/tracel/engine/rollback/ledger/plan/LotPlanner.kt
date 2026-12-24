package com.tracel.engine.rollback.ledger.plan

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.ledger.repository.PlacedRun
import com.tracel.engine.ledger.repository.PlacedRuns
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackPlan
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.RollbackTarget

/**
 * Plans what a rollback has to do in the ledger, without changing it.
 *
 * Lots nobody touched since are taken as they are, whole packs at a time. The rest
 * is followed to where it is now by a [LotTracer].
 */
@RunsOn(ThreadContext.ASYNC)
public class LotPlanner(
    private val repo: LotRepository,
    private val maxTransformDepth: Int = 32,
    vanished: Set<HolderId> = emptySet(),
    structural: Boolean = true,
    covered: Set<HolderId>? = null,
    private val target: RollbackTarget? = null,
) {
    private val reach = LotReach(vanished, structural, covered)
    private var builtLots = 0

    public val placedAndUnreachable: Int get() = builtLots

    public suspend fun plan(rootLots: List<LotId>): RollbackPlan = repo.reading { plan(repo.placedRuns(rootLots)) }

    /**
     * Plans for roots already looked up. Whoever carries the plan out has to check that nothing moved since.
     */
    public suspend fun plan(placed: PlacedRuns): RollbackPlan = repo.reading {
        val [untouched, builtIn] = placed.runs.partition { reach.canTake(it.holder) }
        val roots = placed.rest + builtIn.flatMap { run -> run.lots.map(::LotId) }

        val tracer = LotTracer(LotGraph.load(repo, roots), reach, maxTransformDepth)
        val found = followed(roots.toSet(), tracer)
        builtLots = tracer.builtCount

        val rootOf = found.rootOf
        val unmade = rootOutputs(tracer.unmakes, rootOf)
        val inRuns = lotsOf(untouched)
        val steps = found.steps.filterNot { step ->
            step is RollbackStep.Take &&
                    (step.lotId in unmade || step.lotId in inRuns || step.holder == homeOf(rootOf[step.lotId]))
        }
        // A run lot is its own root even where another one led to it first
        if (untouched.isNotEmpty()) rootOf.keys.removeAll { it !in unmade && it in inRuns }

        RollbackPlan(
            steps = buildList {
                addAll(this@LotPlanner.stillConsumed(tracer.unmakes))
                addAll(steps)
                untouched.flatMapTo(this) { this@LotPlanner.takeRuns(it, unmade) }
            },
            rootOf = rootOf,
            settled = found.settled,
        )
    }

    private fun followed(roots: Set<LotId>, tracer: LotTracer): Found {
        val found = Found()
        val stack = ArrayDeque<Pair<LotId, LotId>>()
        for (root in roots.sortedByDescending { it.raw }) stack.addLast(root to root)

        while (stack.isNotEmpty()) {
            val [lot, root] = stack.removeLast()
            when (val at = tracer.trace(lot)) {
                is LotLocation.Gone -> Unit
                is LotLocation.Settled -> found.settled += lot
                is LotLocation.Held -> if (found.rootOf.putIfAbsent(lot, root) == null) {
                    found.steps += stepFor(lot, at)
                }

                is LotLocation.Split -> for (piece in at.children) {
                    // The root was seen for the first time on its way out: only its pieces know where it was
                    val knowsBetter = piece in roots && homeOf(root) == SEEN_LATE
                    stack.addLast(piece to if (knowsBetter) piece else root)
                }
            }
        }
        return found
    }

    private fun stepFor(lot: LotId, at: LotLocation.Held): RollbackStep {
        val holder = at.holder
        return when {
            reach.hasVanished(holder) -> RollbackStep.Mint(lot, at.quantity, SinkKind.UNTRACKED_GAP)
            holder is HolderId.Sink -> RollbackStep.Mint(lot, at.quantity, holder.kind)
            else -> RollbackStep.Take(lot, at.quantity, holder)
        }
    }

    private fun rootOutputs(unmakes: List<RollbackStep.Unmake>, rootOf: MutableMap<LotId, LotId>): Set<LotId> {
        val outputs = HashSet<LotId>()
        for ((val outputs1 = outputs, val inputs) in unmakes) {
            val root = rootOf[inputs.firstOrNull()?.lotId]
            for ((lotId) in outputs1) {
                rootOf.putIfAbsent(lotId, root ?: lotId)
                outputs += lotId
            }
        }
        return outputs
    }

    private suspend fun stillConsumed(unmakes: List<RollbackStep.Unmake>): List<RollbackStep.Unmake> {
        if (unmakes.isEmpty()) return unmakes
        val ingredients = unmakes.flatMapTo(LinkedHashSet()) { step -> step.inputs.map { it.lotId } }
        val holders = repo.currentHoldersOf(ingredients)
        val edges = repo.edgesFromAll(ingredients)
        return unmakes.map { step ->
            step.copy(
                inputs = step.inputs.filter { [lot] ->
                    lot !in holders && edges[lot].orEmpty().none { it is LotEdge.Split }
                },
            )
        }
    }

    private fun takeRuns(run: PlacedRun, unmade: Set<LotId>): List<RollbackStep.TakeRun> {
        val taken = run.lots.indices.filter { k ->
            val lot = LotId(run.lots[k])
            lot !in unmade && homeOf(lot) != run.holder
        }
        return taken.chunked(MAX_RUN) { part ->
            RollbackStep.TakeRun(
                lots = LongArray(part.size) { run.lots[part[it]] },
                quantities = LongArray(part.size) { run.quantities[part[it]] },
                holder = run.holder,
            )
        }
    }

    private fun lotsOf(runs: List<PlacedRun>): SortedLots {
        val all = LongArray(runs.sumOf { it.lots.size })
        var at = 0
        for (run in runs) {
            run.lots.copyInto(all, at)
            at += run.lots.size
        }
        all.sort()
        return SortedLots(all)
    }

    private fun homeOf(root: LotId?): HolderId? = when (target) {
        null -> null
        is RollbackTarget.Uniform -> target.holder
        is RollbackTarget.PerRoot -> root?.let { target.byRoot[it] }
    }

    private class Found {
        val steps = ArrayList<RollbackStep>()
        val rootOf = LinkedHashMap<LotId, LotId>()
        val settled = LinkedHashSet<LotId>()
    }

    private class SortedLots(private val sorted: LongArray) {
        operator fun contains(lot: LotId): Boolean = sorted.binarySearch(lot.raw) >= 0
    }

    companion {
        private val SEEN_LATE = HolderId.Source(SourceKind.WORLDGEN)

        private const val MAX_RUN = 4096
    }
}
