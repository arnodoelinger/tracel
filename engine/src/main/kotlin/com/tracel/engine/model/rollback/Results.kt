package com.tracel.engine.model.rollback

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.log.SeqSet
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.world.LookupRegion
import com.tracel.engine.model.world.WorldId

/**
 * Apply the outcome of rollback.
 *
 * Refusals shared with undo: [Unreachable], [Blocked].
 */
public sealed interface RollbackResult {
    public data class Done(
        val job: RollbackJobId,
        val plan: Planned,
        val structure: StructureReport,
        val material: RestorationReport,
    ) : RollbackResult

    public data object Stale : RollbackResult
}

/**
 * Undo outcome. Refusals shared with apply: [Unreachable], [Blocked].
 */
public sealed interface UndoResult {
    public data class Done(
        val job: RollbackJobId,
        val structure: StructureReport,
        val material: RestorationReport,
        val steps: List<UndoStep>,
    ) : UndoResult

    public data object NotFound : UndoResult

    public data object AlreadyUndone : UndoResult

    public data class OutOfOrder(val job: RollbackJobId, val newer: List<RollbackJobId>) : UndoResult

    public data class Failed(val reason: String) : UndoResult
}

/**
 * Reachability before the ledger mutates.
 *
 * Not [Ok] means [Unreachable].
 */
public sealed interface PreflightResult {
    public data object Ok : PreflightResult
}

/**
 * One reason to refuse before anything moves. Each check knows one thing and nothing else.
 */
public fun interface PreflightCheck<in T> {
    public fun check(subject: T): PreflightResult
}

/**
 * The first refusal any of these checks gives for [subject], or [PreflightResult.Ok].
 */
public fun <T> List<PreflightCheck<T>>.firstRefusal(subject: T): PreflightResult {
    for (check in this) {
        val result = check.check(subject)
        if (result !is PreflightResult.Ok) return result
    }
    return PreflightResult.Ok
}

/**
 * Nothing was changed, and nothing was started: something the job needs is out of reach.
 *
 * The same refusal from preflight, apply and undo.
 */
public sealed interface Refused : PreflightResult, RollbackResult, UndoResult

/**
 * Nothing was changed: other jobs still hold leases on these lots.
 */
public data class Blocked(val conflicts: Map<LotId, RollbackJobId>) : RollbackResult, UndoResult

/**
 * Nothing was changed: [holder] is out of reach.
 */
public data class Unreachable(val holder: HolderId, val reason: String) : Refused

/**
 * Nothing was changed: [world] is not loaded, so nothing in it can be touched.
 */
public data class WorldMissing(val world: WorldId) : Refused

/**
 * Planned, not yet applied rollback.
 */
public data class Planned(
    val composite: CompositeRollbackPlan,
    val target: RollbackTarget,
    val roots: List<LotId>,
    val vanished: Set<HolderId> = emptySet(),
    val witness: Long? = null,
    val flushed: Boolean = true,
    val placedAndUnreachable: Int = 0,
    val targetTimeMillis: Long? = null,
    val structural: Boolean = true,
    val covered: Set<HolderId>? = null,
    val by: HolderId? = null,
    val imported: Int = 0,
    val asItStood: LookupRegion? = null,
    val taken: SeqSet = SeqSet(),
    val foreign: List<ForeignStep> = emptyList(),
    val beyond: BeyondHistory? = null,
)

/**
 * A logged record whose effect lives outside the world, in someone else's hands.
 *
 * Whether a rollback took it back is what the log's rolled-back marks say. What its
 * owner was last told is [undone]; the two disagree only between a rollback, or its undo,
 * and the owner hearing of it, and then the owner is told.
 */
public data class ForeignStep(
    public val seq: Long,
    public val kind: String,
    public val text: String,
    public val undone: Boolean = false,
    public val generation: Int = 0,
    public val job: Long? = null,
)
