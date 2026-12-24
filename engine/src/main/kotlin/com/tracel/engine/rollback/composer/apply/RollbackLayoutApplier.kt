package com.tracel.engine.rollback.composer.apply

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.rollback.CompositeRollbackPlan
import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.StructurePass
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.loose
import com.tracel.engine.model.rollback.packed
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.rollback.material.Cargo
import com.tracel.engine.rollback.material.deltas.Deltas
import com.tracel.engine.rollback.material.deltas.hullsEmptiedBy
import com.tracel.engine.rollback.material.deltas.hullsFilledBy
import com.tracel.engine.rollback.structure.places
import com.tracel.engine.rollback.structure.setAside
import com.tracel.engine.rollback.structure.spawned
import com.tracel.engine.rollback.world.Rules
import java.util.UUID

/**
 * Which steps go in which wait, and how. Worked out once, before anything moves.
 */
internal class ApplyLayout(
    val createNow: List<StructureStep>,
    val prompt: List<StructureStep>,
    val deferred: List<StructureStep>,
    val respawning: Set<UUID>,
    val creating: StructurePass,
    val removing: StructurePass,
) {
    /**
     * Whether an entity that has to go is itself one of the drops [deltas] take from.
     */
    fun removesDropOf(deltas: Deltas): Boolean =
        deferred.any { it is StructureStep.RemoveEntity && HolderId.ItemEntity(it.entity) in deltas }
}

/**
 * Sorts steps into their wait and cargo bucket once, so the waits themselves stay dumb.
 */
internal class Layouts(
    private val cargo: Cargo,
    private val rules: Rules,
) {
    suspend fun of(
        composite: CompositeRollbackPlan,
        deltas: Deltas,
        strict: Boolean,
    ): ApplyLayout {
        (val create, val destroy) = composite

        // Contested cells wait on cargo. Other destroys must not serialize on a thread hop
        val contested = deltas.keys.places()
        // Destroying a hull beside the ledger leads to "entity no longer exists"
        val [entities, blocks] = destroy.loose().partition { it is StructureStep.RemoveEntity }
        val [deferredBlocks, prompt] = Joined.of(destroy.packed() + listOf(blocks)).setAside(contested) { it.at in contested }

        // SetBlock into a hanging's cell pops it (the world drops it = dupe). Wait until hangings are gone
        val waiting = entities.mapTo(HashSet()) { it.at }
        // Creates on emptied cells too: grass-over-dispenser is a SetBlock while the ledger
        // still empties arrows. Run beside the take and it refuses, then grass never lands.
        // A cell that only receives is the opposite: the container has to stand before it can be filled.
        waiting += deltas.filterValues { moved -> moved.values.any { it < 0L } }.keys.places()
        val [createLater, createFirst] = create.setAside(waiting) { it is StructureStep.SetBlock && it.at in waiting }

        // Whatever hangs on a cell that waits has to wait with it, or it finds nothing to hang on
        val beside = createLater.flatMapTo(HashSet()) { it.at.neighbours() }
        val [hangsOnLater, createNow] = createFirst.setAside(beside) {
            it is StructureStep.SetBlock && it.at in beside && !rules.standsAlone(it.target)
        }

        // Un-ledgered cargo in a container is real: refuse, and don't dump
        val pass = StructurePass(force = !strict, dumpHeldCargo = false, driftOnly = true)
        val respawning = create.spawned()
        return ApplyLayout(
            createNow = createNow,
            prompt = prompt,
            deferred = buildList {
                addAll(entities)
                addAll(deferredBlocks)
                addAll(createLater)
                addAll(hangsOnLater)
            },
            respawning = respawning,
            // Ledger-filled hulls: strip the snapshot or the sword dupes. Unbooked (creative / pre-plugin): keep cargo
            creating = pass.copy(keepCargoFor = respawning - hullsFilledBy(deltas)),
            removing = pass.copy(
                ledgerCargoFor = hullsEmptiedBy(deltas),
                ledgerHeldBy = cargo.heldBy(entities.map { (it as StructureStep.RemoveEntity).entity }),
            ),
        )
    }
}

private fun BlockPos.neighbours(): List<BlockPos> = listOf(
    copy(x = x + 1), copy(x = x - 1), copy(y = y + 1), copy(y = y - 1), copy(z = z + 1), copy(z = z - 1),
)
