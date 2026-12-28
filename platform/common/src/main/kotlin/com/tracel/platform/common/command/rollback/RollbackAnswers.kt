package com.tracel.platform.common.command.rollback

import com.tracel.api.item.ItemHolder
import com.tracel.api.rollback.RollbackError
import com.tracel.api.world.NamespacedName
import com.tracel.engine.rollback.job.RollbackTracker
import com.tracel.platform.common.api.entityTypes
import com.tracel.platform.common.command.tree.Caller
import com.tracel.platform.common.monitoring.Telemetry
import com.tracel.platform.common.util.text.confirmHint
import com.tracel.platform.common.util.text.failed
import com.tracel.platform.common.util.text.needed
import com.tracel.platform.common.util.text.said
import com.tracel.platform.common.util.text.send
import com.tracel.platform.common.util.text.tr
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.kyori.adventure.text.Component

private const val LOOK_MILLIS = 50L

/**
 * What a rollback and its undo both have to say.
 *
 * [nothing] is what to try when there is nothing to be done.
 */
internal class RollbackAnswers(
    private val desk: RollbackDesk,
    private val limits: () -> RollbackLimits,
    private val nothing: () -> Component,
) {
    /**
     * Says why [what], a rollback or an undo, did not happen.
     */
    fun refuse(caller: Caller, error: RollbackError, what: String, planning: Boolean = false) {
        fun because(counted: String, reason: Component, hint: Component) {
            if (what == "undo") Telemetry.undo(counted) else Telemetry.rollback(counted)
            caller.failed("$what.failed", reason, hint)
        }

        fun unreachable(reason: Component) = because("unreachable", reason, tr("rollback.hint.unreachable"))
        fun unreachable(holder: ItemHolder, reason: String) =
            unreachable(tr("rollback.reason.unreachable", "holder" to desk.describe(holder), "reason" to reason))

        fun broken(message: String) {
            val reason = Component.text(said(message))
            if (planning) because("plan failed", tr("rollback.reason.plan_failed", "reason" to reason), tr("rollback.hint.again"))
            else because("failed", reason, tr("rollback.hint.again"))
        }

        when (error) {
            RollbackError.Busy -> caller.send("common.busy")
            RollbackError.NotUndoable -> because("already undone", tr("undo.reason.already"), nothing())
            is RollbackError.OutOfOrder ->
                because("out of order", tr("undo.reason.out_of_order"), tr("undo.hint.out_of_order"))

            is RollbackError.Unreachable -> unreachable(error.holder, error.reason)
            is RollbackError.AddonMissing -> unreachable(error.holder, error.reason)
            is RollbackError.WorldNotLoaded ->
                unreachable(tr("rollback.reason.world_not_loaded", "world" to error.world))

            is RollbackError.Stale ->
                because("stale", tr("rollback.reason.stale", "attempts" to error.attempts), tr("rollback.hint.stale"))

            is RollbackError.Blocked -> because("blocked", tr("rollback.reason.blocked"), tr("rollback.hint.blocked"))
            is RollbackError.Failed -> broken(error.message)
            is RollbackError.Unsupported -> broken(error.reason)
            else -> broken(error.toString())
        }
    }

    /**
     * Runs [work], a rollback nobody has agreed to yet, and asks [caller] as soon as it turns out to be too much.
     */
    suspend fun askingEarly(caller: Caller, work: suspend () -> Unit): Unit = coroutineScope {
        val tracker = RollbackTracker.here() ?: return@coroutineScope work()
        val planning = launch { work() }
        while (planning.isActive && tracker.isPlanning) {
            val many = tracker.blocks > limits().blocks
            val alive = tracker.alive
            if ((many || alive.size > limits().entities && entityTypes(alive).values.sum() > limits().entities) && tracker.callOff()) {
                planning.cancel()
                if (many) caller.needed(tr("rollback.too_many", "limit" to limits().blocks), confirmHint())
                else asksToConfirm(caller, 0) { entityTypes(alive) }
            }
            delay(LOOK_MILLIS.milliseconds)
        }
    }

    /**
     * Whether it is too much to go on without a yes. Asks [caller] for it,
     * unless [tracker] says that was done while it was planned.
     */
    fun asksToConfirm(
        caller: Caller,
        blocks: Int,
        tracker: RollbackTracker? = null,
        entities: () -> Map<NamespacedName, Int>,
    ): Boolean {
        val info = if (blocks > limits().blocks) {
            tr("rollback.blocks", "count" to blocks, "limit" to limits().blocks)
        } else {
            val found = entities()
            val count = found.values.sum()
            if (count <= limits().entities) return false
            tr("rollback.entities", "count" to count, "mostly" to mostly(found), "limit" to limits().entities)
        }
        if (tracker?.callOff() != false) caller.needed(info, confirmHint())
        return true
    }
}

private fun mostly(found: Map<NamespacedName, Int>): Component {
    val [type, count] = found.maxByOrNull { it.value } ?: return tr("rollback.mostly.mixed")
    return if (found.size == 1) tr("rollback.mostly.all", "type" to type.value)
    else tr("rollback.mostly.most", "type" to type.value, "count" to count)
}
