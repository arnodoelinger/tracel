package com.tracel.engine.rollback.composer.planning

import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.FlowLot
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.holder.SinkKind
import com.tracel.engine.model.holder.SourceKind
import com.tracel.engine.model.holder.blockPos
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.lot.LotId
import com.tracel.engine.model.rollback.RollbackTarget
import com.tracel.engine.model.transaction.Transaction
import com.tracel.engine.model.world.BlockPos
import java.util.*
import java.util.UUID
import kotlin.math.abs

private const val PAIR_BEFORE_MS = 2_000L
private const val PAIR_AFTER_MS = 15_000L

/**
 * Records where a lot's item traces back to before the window opened — the "home" that undo
 * will eventually put it back into.
 */
public fun MutableMap<LotId, HolderId>.rootedAt(
    lot: LotId,
    source: HolderId,
    keepOn: Set<UUID> = emptySet(),
) {
    val current = this[lot]
    if (source is HolderId.Player && current is HolderId.Entity && current.uuid in keepOn) return
    if (source !is HolderId.Source) {
        put(lot, source)
        return
    }
    if (containsKey(lot)) return
    put(lot, source)
}

/**
 * [rootedAt] for one flow of a transaction.
 */
public fun MutableMap<LotId, HolderId>.rootedByFlow(
    lot: LotId,
    from: HolderId,
    passedThrough: Map<HolderId, HolderId>,
    keepOn: Set<UUID> = emptySet(),
) {
    val mint = passedThrough[from]
    if (mint == null) rootedAt(lot, from, keepOn) else put(lot, mint)
}

/**
 * Catches an item that was minted into a mob and immediately moved out of it, in the same
 * transaction.
 */
public fun Transaction.mintedStraightThrough(): Map<HolderId, HolderId> {
    var mintedInto: MutableMap<Pair<HolderId, ItemKey>, HolderId>? = null
    for ([itemKey, _, source, into, kind] in flows) {
        if (kind != FlowKind.MINT) continue
        if (into !is HolderId.Entity) continue
        if (source !is HolderId.Source) continue
        (mintedInto ?: HashMap<Pair<HolderId, ItemKey>, HolderId>().also { mintedInto = it })[into to itemKey] =
            source
    }
    val minted = mintedInto ?: return emptyMap()
    val out = HashMap<HolderId, HolderId>(minted.size)
    for ((val itemKey, val source, val kind) in flows) {
        if (kind != FlowKind.MOVE) continue
        val from = minted[source to itemKey] ?: continue
        out[source] = from
    }
    return out
}

/**
 * Gap mints that are the other half of a burn: the differ saw one move as two,
 * a burn from the giver and, a moment later, a mint into the taker.
 *
 * Rolling back the burn hands the item to its old holder; the mint has to go with it,
 * or the item is in two places. Whole lots only, and no more than the burn covers.
 *
 * @return the mint lots, each rooted at [SourceKind.UNTRACKED_GAP] so the rollback takes
 * them out of the world.
 */
public fun pairedGapMints(txns: List<Transaction>, lotsOf: (Transaction) -> List<FlowLot>): Map<LotId, HolderId> {
    class Half(val key: ItemKey, val at: Long, val lot: LotId, val size: Long)

    val burns = ArrayList<Half>()
    val mints = ArrayList<Half>()
    for (txn in txns) {
        for ((flowIndex, lotId, quantity) in lotsOf(txn)) {
            (val itemKey, val source, val destination) = txn.flows.getOrNull(flowIndex) ?: continue
            val half = Half(itemKey, txn.epochMillis, lotId, quantity.raw)
            when {
                (destination as? HolderId.Sink)?.kind == SinkKind.UNATTRIBUTED && source !is HolderId.Source ->
                    burns += half

                (source as? HolderId.Source)?.kind == SourceKind.UNTRACKED_GAP && destination !is HolderId.Sink ->
                    mints += half
            }
        }
    }
    if (burns.isEmpty() || mints.isEmpty()) return emptyMap()

    val out = HashMap<LotId, HolderId>()
    for (burn in burns.sortedBy { it.at }) {
        var need = burn.size
        val near = mints.filter {
            it.key == burn.key && it.lot !in out && it.at - burn.at in -PAIR_BEFORE_MS..PAIR_AFTER_MS
        }
        for (mint in near.sortedBy { abs(it.at - burn.at) }) {
            if (need <= 0L) break
            if (mint.size > need) continue
            need -= mint.size
            out[mint.lot] = HolderId.Source(SourceKind.UNTRACKED_GAP)
        }
    }
    return out
}

/**
 * For every lot still sitting in a "sink" (something the item was consumed into,
 * e.g. fire), walk up its split ancestry via [parentOf] until an ancestor rooted
 * at a "source" turns up, and inherit that "source" instead of the container.
 *
 * That way the burned half vanishes on undo like it should, while a genuinely real
 * lot (never touched by a "source") keeps its real root untouched.
 */
public fun MutableMap<LotId, HolderId>.inheritMintedBurns(
    sittingAt: Map<LotId, HolderId>,
    parentOf: Map<LotId, LotId>,
) {
    for (lot in keys.toList()) {
        if (sittingAt[lot] !is HolderId.Sink) continue
        var id = lot
        val seen = HashSet<LotId>()
        while (seen.add(id)) {
            val origin = this[id]
            if (origin is HolderId.Source) {
                val seenLate = origin.kind == SourceKind.WORLDGEN && this[lot] !is HolderId.ItemEntity
                if (!seenLate) this[lot] = origin
                break
            }
            id = parentOf[id] ?: break
        }
    }
}

/**
 * A root that was a container, then got blown up, then had something else placed in the same spot
 * has nowhere sane to go back to — restoring "into" that cell would either resurrect the wrong
 * block or land in whatever replaced it. Such roots on [vanished] cells go back unattributed.
 */
public fun RollbackTarget.awayFromAirToAir(vanished: Set<BlockPos>): RollbackTarget =
    if (vanished.isEmpty()) this else unrootedWhere { home ->
        val at = home.blockPos()
        at != null && at in vanished
    }

/**
 * Same for roots at entities, standing or placed, that are [gone].
 */
public fun RollbackTarget.awayFromEntitiesGone(gone: Set<UUID>): RollbackTarget =
    if (gone.isEmpty()) this else unrootedWhere { home ->
        val uuid = (home as? HolderId.Entity)?.uuid ?: (home as? HolderId.PlacedEntity)?.uuid
        uuid != null && uuid in gone
    }

// Accounted for, without pretending there is still a home
private fun RollbackTarget.unrootedWhere(lost: (HolderId) -> Boolean): RollbackTarget {
    if (this !is RollbackTarget.PerRoot || byRoot.values.none(lost)) return this
    val next = byRoot.mapValuesTo(HashMap(byRoot.size)) { [_, home] ->
        if (lost(home)) HolderId.Source(SourceKind.UNATTRIBUTED) else home
    }
    return RollbackTarget.PerRoot(next)
}
