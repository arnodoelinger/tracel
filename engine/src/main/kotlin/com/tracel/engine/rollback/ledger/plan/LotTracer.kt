package com.tracel.engine.rollback.ledger.plan

import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.lot.LotEdge
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.LotContribution
import com.tracel.engine.model.rollback.RollbackStep
import com.tracel.engine.model.rollback.UnmadeOutput

/**
 * Follows lots through splits and crafts to where their material is now, and collects
 * the crafts that have to be [unmakes] to get it back.
 *
 * A craft is unmade only if all it made can be paid for it. Otherwise its ingredients
 * would come back for free.
 */
internal class LotTracer(
    private val graph: LotGraph,
    private val reach: LotReach,
    private val maxCrafts: Int,
) {
    /**
     * A lot, and how many crafts lie between it and the root.
     */
    private data class Slot(val lot: LotId, val crafts: Int)

    // By what was made, not by the craft: undone and rolled back again, one output has ingredients
    // from both times.
    private val unmakeOf = LinkedHashMap<LotId, RollbackStep.Unmake>()
    private val built = HashSet<LotId>()
    private val attempts = Attempts()

    private val traced = HashMap<Slot, LotLocation>()
    private val notWhole = HashSet<Slot>()

    // Who gets which piece depends on who asked first, so nothing that rests on a share
    // is known for good.
    private val sharedOut = HashMap<LotId, MutableSet<LotId>>()
    private val restsOnShare = HashSet<Slot>()
    private var sharesAsked = 0

    val unmakes: List<RollbackStep.Unmake> get() = unmakeOf.values.toList()
    val builtCount: Int get() = built.size

    fun trace(lot: LotId): LotLocation = trace(Slot(lot, crafts = 0))

    private fun trace(slot: Slot): LotLocation {
        traced[slot]?.let { known ->
            if (slot in restsOnShare) sharesAsked++
            return known
        }
        val askedBefore = sharesAsked
        val location = locate(slot)
        if (sharesAsked != askedBefore) restsOnShare += slot
        traced[slot] = location
        attempts.onFailure { traced -= slot }
        return location
    }

    private fun locate(slot: Slot): LotLocation {
        val lot = slot.lot
        if (graph.isCompensated(lot)) return LotLocation.Settled

        val pieces = graph.piecesOf(lot)
        if (pieces.isNotEmpty()) return LotLocation.Split(pieces)

        val holder = graph.holderOf(lot)
        if (holder != null) return placedAt(holder, lot)

        val crafts = graph.craftsFrom(lot)
        if (crafts.isNotEmpty() && slot.crafts >= maxCrafts) {
            return LotLocation.Held(HolderId.Sink(SinkKind.UNTRACKED_GAP), graph.lot(lot).quantity)
        }
        return crafts.firstNotNullOfOrNull { throughCraft(it, slot.crafts + 1) } ?: LotLocation.Gone
    }

    private fun placedAt(holder: HolderId, lot: LotId): LotLocation {
        if (!reach.staysBuilt(holder)) return LotLocation.Held(holder, graph.lot(lot).quantity)
        if (built.add(lot)) attempts.onFailure { built -= lot }
        return LotLocation.Gone
    }

    private fun throughCraft(craft: LotEdge.Transform, crafts: Int): LotLocation? {
        val output = Slot(craft.child, crafts)
        return when (val made = trace(output)) {
            is LotLocation.Gone -> null
            is LotLocation.Settled -> made
            is LotLocation.Held -> {
                if (reach.canUnmake(made.holder)) {
                    unmake(craft, listOf(UnmadeOutput(craft.child, made.holder)))
                    LotLocation.Held(made.holder, craft.quantity)
                } else {
                    // Burned or despawned: the ingredient is lost with it, and is compensated on its own
                    val lostTo = made.holder as? HolderId.Sink ?: HolderId.Sink(SinkKind.UNTRACKED_GAP)
                    LotLocation.Held(lostTo, craft.quantity)
                }
            }

            is LotLocation.Split -> {
                val pieces = wholeOutput(output, made) ?: return shareOf(craft, made)
                unmake(craft, pieces)
                LotLocation.Held(pieces.first().holder, craft.quantity)
            }
        }
    }

    private fun unmake(craft: LotEdge.Transform, outputs: List<UnmadeOutput>) {
        if (craft.child in unmakeOf) return
        unmakeOf[craft.child] = RollbackStep.Unmake(
            outputs,
            graph.ingredientsOf(craft.child).map { (val parent, val quantity) -> LotContribution(parent, quantity) },
            craft.craftedBy,
            outputs.first().holder,
        )
        attempts.onFailure { unmakeOf -= craft.child }
    }

    private fun wholeOutput(output: Slot, split: LotLocation.Split): List<UnmadeOutput>? {
        val canRemember = output !in restsOnShare
        if (canRemember && output in notWhole) return null

        val askedBefore = sharesAsked
        val pieces = attempts.attempt {
            piecesOf(split, output.crafts)?.takeIf { pieces ->
                pieces.isNotEmpty() && pieces.all { it.holder == pieces.first().holder } &&
                        pieces.sumOf { graph.lot(it.lotId).quantity.raw } == graph.lot(output.lot).quantity.raw
            }
        }
        if (pieces == null && canRemember && sharesAsked == askedBefore) notWhole += output
        return pieces
    }

    private fun piecesOf(split: LotLocation.Split, crafts: Int): List<UnmadeOutput>? {
        val pieces = ArrayList<UnmadeOutput>()
        val frontier = ArrayDeque(split.children)
        val seen = HashSet<LotId>()
        while (frontier.isNotEmpty()) {
            val piece = frontier.removeFirst()
            if (!seen.add(piece)) continue
            when (val at = trace(Slot(piece, crafts))) {
                is LotLocation.Held -> if (reach.canUnmake(at.holder)) {
                    pieces += UnmadeOutput(piece, at.holder)
                } else {
                    return null
                }

                is LotLocation.Split -> frontier += at.children
                is LotLocation.Settled, is LotLocation.Gone -> return null
            }
        }
        return pieces
    }

    private fun shareOf(craft: LotEdge.Transform, made: LotLocation.Split): LotLocation {
        val ingredients = graph.ingredientsOf(craft.child)
        val total = ingredients.sumOf { it.quantity.raw }
        if (ingredients.size <= 1 || total <= 0L) return made

        sharesAsked++
        var owed = graph.lot(craft.child).quantity.raw * craft.quantity.raw / total
        val taken = sharedOut.getOrPut(craft.child) { HashSet() }
        val share = ArrayList<LotId>()
        for (piece in made.children.sortedByDescending { graph.lot(it).quantity.raw }) {
            val size = graph.lot(piece).quantity.raw
            if (size > owed || !taken.add(piece)) continue
            attempts.onFailure { taken -= piece }
            share += piece
            owed -= size
        }
        return LotLocation.Split(share)
    }
}
