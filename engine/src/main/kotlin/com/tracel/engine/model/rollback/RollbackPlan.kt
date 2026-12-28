package com.tracel.engine.model.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.lot.LotId

/**
 * The ordered steps a rollback needs to run. [RollbackStep.Unmake] steps
 * always come before the [RollbackStep.Take]s that depend on their output
 * existing again.
 */
public data class RollbackPlan(
    public val steps: List<RollbackStep>,
    public val rootOf: Map<LotId, LotId> = emptyMap(),
    public val settled: Set<LotId> = emptySet(),
) {
    public val mintCount: Int get() = steps.count { it is RollbackStep.Mint || it is RollbackStep.Debt }
    public val unmakeCount: Int get() = steps.count { it is RollbackStep.Unmake }

    public val takeCount: Int
        get() = steps.sumOf { step ->
            when (step) {
                is RollbackStep.Take -> 1
                is RollbackStep.TakeRun -> step.size
                else -> 0
            }
        }

    public val itemsMinted: Long
        get() = steps.sumOf { if (it is RollbackStep.Mint || it is RollbackStep.Debt) it.quantity.raw else 0L }

    public val itemsTaken: Long
        get() = steps.sumOf { step ->
            when (step) {
                is RollbackStep.Take -> step.quantity.raw
                is RollbackStep.TakeRun -> step.quantities.sum()
                else -> 0L
            }
        }

    public val holders: Set<HolderId>
        get() = buildSet {
            for (step in steps) when (step) {
                is RollbackStep.Take -> add(step.holder)
                is RollbackStep.TakeRun -> add(step.holder)
                is RollbackStep.Unmake -> {
                    add(step.holder)
                    for ([_, holder] in step.outputs) add(holder)
                }

                is RollbackStep.Mint, is RollbackStep.Debt -> Unit
            }
        }

    public val touchedLots: Set<LotId>
        get() = buildSet {
            for (step in steps) when (step) {
                is RollbackStep.OfLot -> add(step.lotId)
                is RollbackStep.TakeRun -> for (k in 0 until step.size) add(step.lotAt(k))
                is RollbackStep.Unmake -> {
                    step.outputs.forEach { add(it.lotId) }
                    step.inputs.forEach { add(it.lotId) }
                }
            }
        }
}

/**
 * Where a rollback puts what it reclaims.
 *
 * [Uniform] is what `/tracel rollback` meant when it took one lot id and a player: everything
 * reclaimed lands in one place, because an admin asked for it by hand.
 *
 * [PerRoot] is what a filter means. "Undo what this player did in the last hour" is not one
 * destination — the gold goes back in the box it came out of, the stone goes back to the
 * coordinate it was mined from — and collapsing that into a single holder would turn a rollback
 * into a very tidy theft.
 */
public sealed interface RollbackTarget {
    /**
     * Everything lands at [holder].
     */
    public data class Uniform(public val holder: HolderId) : RollbackTarget

    /**
     * Everything traced from a root lot lands at that root's own holder in [byRoot].
     */
    public data class PerRoot(public val byRoot: Map<LotId, HolderId>) : RollbackTarget
}

/**
 * Where what a rollback reclaims from [lotId] is delivered under this target.
 */
public fun RollbackTarget.destinationFor(plan: RollbackPlan, lotId: LotId): HolderId = when (this) {
    is RollbackTarget.Uniform -> holder
    is RollbackTarget.PerRoot -> {
        val root = plan.rootOf[lotId] ?: lotId
        byRoot[root] ?: error("No destination for lot $lotId (root $root) — the plan and the target disagree.")
    }
}

/**
 * A plan the caller has already worked out.
 */
public data class PreparedPlan(public val plan: RollbackPlan, public val witness: Long)

/**
 * Mints the rollback folded into a delivery of the same key: the ones an undo may fold back.
 */
public fun RollbackPlan.noiseMints(): Set<LotId> =
    steps.mapNotNullTo(HashSet()) { step -> (step as? RollbackStep.Mint)?.takeIf { it.reason == SinkKind.UNATTRIBUTED }?.lotId }
