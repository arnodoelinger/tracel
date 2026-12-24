package com.tracel.engine.rollback.ledger.plan

import com.tracel.engine.ledger.repository.LotRepository
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.lot.Lot
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId

/**
 * Everything that became of some lots, read from the ledger once: what they were split into, what was
 * crafted from them, and where all of that is now.
 */
internal class LotGraph private constructor(
    private val edgesFrom: Map<LotId, List<LotEdge>>,
    private val edgesInto: Map<LotId, List<LotEdge>>,
    private val lots: Map<LotId, Lot>,
    private val holders: Map<LotId, HolderId>,
) {
    fun lot(id: LotId): Lot = lots.getValue(id)

    fun holderOf(id: LotId): HolderId? = holders[id]

    fun isCompensated(id: LotId): Boolean = edgesFrom[id].orEmpty().any { it is LotEdge.Compensate }

    fun piecesOf(id: LotId): List<LotId> = edgesFrom[id].orEmpty().filterIsInstance<LotEdge.Split>().map { it.child }

    fun craftsFrom(id: LotId): List<LotEdge.Transform> =
        edgesFrom[id].orEmpty().filterIsInstance<LotEdge.Transform>().sortedByDescending { it.craftedBy.raw }

    fun ingredientsOf(output: LotId): List<LotEdge.Transform> =
        edgesInto[output].orEmpty().filterIsInstance<LotEdge.Transform>()

    companion {
        suspend fun load(ledger: LotRepository, roots: Collection<LotId>): LotGraph {
            val edgesFrom = HashMap<LotId, List<LotEdge>>()
            val crafted = LinkedHashSet<LotId>()
            var frontier: Collection<LotId> = roots.toSet()
            while (frontier.isNotEmpty()) {
                val found = ledger.edgesFromAll(frontier)
                edgesFrom += found
                val next = LinkedHashSet<LotId>()
                for (edge in found.values.asSequence().flatten()) {
                    if (edge is LotEdge.Compensate) continue
                    if (edge is LotEdge.Transform) crafted += edge.child
                    if (edge.child !in edgesFrom) next += edge.child
                }
                frontier = next
            }
            if (edgesFrom.isEmpty()) return LotGraph(emptyMap(), emptyMap(), emptyMap(), emptyMap())
            return LotGraph(
                edgesFrom = edgesFrom,
                edgesInto = if (crafted.isEmpty()) emptyMap() else ledger.edgesIntoAll(crafted),
                lots = ledger.lotsOfAll(edgesFrom.keys),
                holders = ledger.currentHoldersOf(edgesFrom.keys),
            )
        }
    }
}
