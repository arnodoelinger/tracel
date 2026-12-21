package com.tracel.engine.rollback.composer

import com.tracel.model.holder.HolderId
import com.tracel.model.holder.blockPos
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.StructureStep
import com.tracel.model.world.BlockPos
import java.util.*

/**
 * Which steps go in which wait, and whose cargo the ledger owns. Worked out once, before anything moves.
 */
public class ApplyLayout(
    public val respawning: Set<UUID>,
    public val keepCargoFor: Set<UUID>,
    public val ledgerCargoFor: Set<UUID>,
    public val ledgerHeldBy: Set<UUID>,
    public val entityDestroy: List<StructureStep>,
    public val prompt: List<StructureStep>,
    public val createNow: List<StructureStep>,
    public val deferred: List<StructureStep>,
)

/**
 * Sorts steps into their wait and cargo bucket once, so the waits themselves stay dumb.
 */
public suspend fun RollbackComposer.layoutOf(
    planned: Planned,
    deltas: Map<HolderId, Map<ItemKey, Long>>,
): ApplyLayout {
    (val create, val destroy) = planned.composite

    // Contested cells wait on cargo. Other destroys must not serialize on a thread hop
    val contested = deltas.keys.mapNotNullTo(HashSet<BlockPos>()) { it.blockPos() }
    val respawning = create.asSequence()
        .filterIsInstance<StructureStep.SpawnEntity>()
        .mapTo(HashSet()) { it.entity }

    // Ledger-filled hulls: strip snapshot or the sword dupes. Unbooked (creative / pre-plugin): keep cargo
    val fedByLedger = filledByLedger(deltas)
    val keepCargoFor = respawning - fedByLedger

    // Removals: refuse if this job's take failed
    val ledgerCargoFor = emptiedByLedger(deltas)

    // Booked cargo the plan missed
    val ledgerHeldBy = host.heldByLedger(
        destroy.asSequence()
            .filterIsInstance<StructureStep.RemoveEntity>()
            .map { it.entity }
            .toList(),
    )

    // Entity cargo is HolderId.Entity. Parallel destroy vs ledger -> "entity no longer exists".
    val [entityDestroy, rest] = destroy.split { it is StructureStep.RemoveEntity }
    val [deferredBlocks, prompt] = rest.split { it.at in contested }

    // SetBlock into a hanging's cell pops it (the world drops it = dupe). Wait until hangings are gone
    val hangingCells = HashSet<BlockPos>(entityDestroy.size)
    for (step in entityDestroy) hangingCells += step.at

    // Creates on contested cells too: grass-over-dispenser is a SetBlock while the ledger
    // still empties arrows. Run beside the take and it refuses, then grass never lands.
    // A cell that only receives is the opposite: the container has to stand before it can be filled.
    val emptying = deltas.entries.mapNotNullTo(HashSet<BlockPos>()) { [holder, keys] ->
        holder.blockPos()?.takeIf { keys.values.any { it < 0L } }
    }
    val [createLater, createFirst] = create.split {
        it is StructureStep.SetBlock && (it.at in hangingCells || it.at in emptying)
    }

    // Whatever hangs on a cell that waits has to wait with it, or it finds nothing to hang on
    val laterCells = createLater.mapTo(HashSet()) { it.at }
    val [hangsOnLater, createNow] = createFirst.split { step ->
        laterCells.isNotEmpty() && step is StructureStep.SetBlock && !host.standsAlone(step.target) && step.at.neighbours().any { it in laterCells }
    }
    val deferred = buildList {
        addAll(entityDestroy)
        addAll(deferredBlocks)
        addAll(createLater)
        addAll(hangsOnLater)
    }

    return ApplyLayout(
        respawning,
        keepCargoFor,
        ledgerCargoFor,
        ledgerHeldBy,
        entityDestroy,
        prompt,
        createNow,
        deferred
    )
}

private inline fun <T> List<T>.split(waits: (T) -> Boolean): Pair<List<T>, List<T>> =
    if (none(waits)) emptyList<T>() to this else partition(waits)

private fun BlockPos.neighbours(): List<BlockPos> = listOf(
    copy(x = x + 1), copy(x = x - 1), copy(y = y + 1), copy(y = y - 1), copy(z = z + 1), copy(z = z - 1),
)
