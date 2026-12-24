package com.tracel.engine.rollback.composer

import com.tracel.model.holder.HolderId
import com.tracel.model.holder.blockPos
import com.tracel.model.item.ItemKey
import com.tracel.model.rollback.Joined
import com.tracel.model.rollback.PackedBlocks
import com.tracel.model.rollback.Planned
import com.tracel.model.rollback.StructureStep
import com.tracel.model.rollback.loose
import com.tracel.model.rollback.packed
import com.tracel.model.rollback.parts
import com.tracel.model.world.BlockPos
import java.util.*

/**
 * Which steps go in which wait, and whose cargo the ledger owns.
 *
 * Worked out once, before anything moves.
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
    val respawning = create.loose().filterIsInstance<StructureStep.SpawnEntity>().mapTo(HashSet()) { it.entity }

    // Ledger-filled hulls: strip snapshot or the sword dupes. Unbooked (creative / pre-plugin): keep cargo
    val fedByLedger = filledByLedger(deltas)
    val keepCargoFor = respawning - fedByLedger

    // Removals: refuse if this job's take failed
    val ledgerCargoFor = emptiedByLedger(deltas)

    // Warning: parallel destroy vs ledger leads to "entity no longer exists" error
    val [entityDestroy, looseRest] = destroy.loose().partition { it is StructureStep.RemoveEntity }
    val rest = Joined.of(destroy.packed() + listOf(looseRest))
    val [deferredBlocks, prompt] = rest.split(contested) { true }

    // Booked cargo the plan missed
    val ledgerHeldBy = host.heldByLedger(entityDestroy.map { (it as StructureStep.RemoveEntity).entity })

    // SetBlock into a hanging's cell pops it (the world drops it = dupe). Wait until hangings are gone
    val hangingCells = HashSet<BlockPos>(entityDestroy.size)
    for (step in entityDestroy) hangingCells += step.at

    // Creates on contested cells too: grass-over-dispenser is a SetBlock while the ledger
    // still empties arrows. Run beside the take and it refuses, then grass never lands.
    // A cell that only receives is the opposite: the container has to stand before it can be filled.
    val emptying = deltas.entries.mapNotNullTo(HashSet<BlockPos>()) { [holder, keys] ->
        holder.blockPos()?.takeIf { keys.values.any { it < 0L } }
    }
    val [createLater, createFirst] = create.split(hangingCells + emptying) { it is StructureStep.SetBlock }

    // Whatever hangs on a cell that waits has to wait with it, or it finds nothing to hang on
    val besideLater = createLater.flatMapTo(HashSet()) { it.at.neighbours() }
    val [hangsOnLater, createNow] = createFirst.split(besideLater) {
        it is StructureStep.SetBlock && !host.standsAlone(it.target)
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

/**
 * The steps [leaves] picks, and the rest.
 *
 * In a tile only the cells in [places] are asked about.
 */
internal inline fun List<StructureStep>.setAside(
    places: Set<BlockPos>,
    leaves: (StructureStep) -> Boolean,
): Pair<List<StructureStep>, List<StructureStep>> {
    val aside = ArrayList<StructureStep>()
    val rest = ArrayList<List<StructureStep>>()
    for (part in parts()) {
        if (part is PackedBlocks && !part.holdsAny(places)) {
            rest += part
            continue
        }
        val [leaving, staying] = part.partition(leaves)
        aside += leaving
        rest += staying
    }
    return aside to Joined.of(rest)
}

private inline fun List<StructureStep>.split(
    cells: Set<BlockPos>,
    waits: (StructureStep) -> Boolean,
): Pair<List<StructureStep>, List<StructureStep>> {
    if (cells.isEmpty()) return emptyList<StructureStep>() to this
    val later = ArrayList<StructureStep>()
    val now = ArrayList<List<StructureStep>>()
    for (part in parts()) {
        if (part is PackedBlocks && !part.holdsAny(cells)) {
            now += part
            continue
        }
        val [waiting, going] = part.partition { it.at in cells && waits(it) }
        later += waiting
        now += going
    }
    return later to Joined.of(now)
}

private fun BlockPos.neighbours(): List<BlockPos> = listOf(
    copy(x = x + 1), copy(x = x - 1), copy(y = y + 1), copy(y = y - 1), copy(z = z + 1), copy(z = z - 1),
)
