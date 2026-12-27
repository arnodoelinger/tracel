package com.tracel.platform.common.capture.material

import com.tracel.engine.capture.CaptureFeature
import com.tracel.engine.capture.CaptureGate
import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.material.Recorder
import com.tracel.engine.capture.material.SnapshotDiffer
import com.tracel.engine.capture.material.WearCapture
import com.tracel.engine.capture.material.craft.CraftRecorder
import com.tracel.engine.capture.material.craft.PlayerCraft
import com.tracel.engine.common.UnitOfWork
import com.tracel.engine.ledger.Ingredient
import com.tracel.engine.ledger.LotLedger
import com.tracel.engine.log.WearLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.flow.Flow
import com.tracel.engine.model.flow.FlowKind
import com.tracel.engine.model.flow.HolderDelta
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.item.Quantity
import com.tracel.engine.model.lot.Product
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.store.ContainerSlotLog
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.common.capture.PendingCaptures
import com.tracel.platform.common.capture.material.drop.BlockRelease
import com.tracel.platform.common.capture.material.drop.BlockReleaseQueue
import com.tracel.platform.common.capture.material.drop.Spilling
import com.tracel.platform.common.capture.material.flow.destroyedFlows
import com.tracel.platform.common.capture.material.flow.ignoranceIsPermanent
import com.tracel.platform.common.server.Ticks
import com.tracel.platform.common.util.geometry.Place
import kotlinx.coroutines.CoroutineScope

/**
 * Items, on their way to the ledger.
 *
 * The usual way is the ring. What the ring has no room for goes through [commits],
 * a queue of its own: events about one holder that must stay in order have to take
 * the same way.
 */
public class MaterialCapture(
    scope: CoroutineScope,
    ticks: Ticks,
    private val unit: UnitOfWork,
    private val ledger: LotLedger,
    wear: WearLog,
    containerSlots: ContainerSlotLog,
    private val ignored: Ignored,
    private val differ: SnapshotDiffer,
    private val recorder: Recorder,
    private val wearCapture: WearCapture,
    pending: PendingCaptures,
    private val gate: CaptureGate,
    private val blockReleases: BlockReleaseQueue,
    private val spills: Spilling,
) : CaptureFeature {
    private val commits = CommitQueue(
        scope = scope,
        unit = unit,
        pending = pending,
    )
    private val crafts = CraftRecorder(recorder, differ, wear, ::ignoranceIsPermanent)
    public val layouts: SlotLayouts = SlotLayouts(containerSlots, commits)
    public val reads: InventoryReads = InventoryReads(
        differ = differ,
        ledger = ledger,
        recorder = recorder,
        commits = commits,
        layouts = layouts,
        capture = this,
    )
    public val automation: AutomationSettle = AutomationSettle(
        ticks = ticks,
        differ = differ,
        recorder = recorder,
        pending = pending,
        capture = this,
        commits = commits,
    )

    override fun move(deed: Deed, item: ItemKey, count: Long, from: HolderId, to: HolderId) {
        if (blockReleases.isIdle && gate.move(deed, item, count, from, to)) return
        val deltas = listOf(HolderDelta(from, item, -count), HolderDelta(to, item, count))
        if (after(deltas) { recorder.record(deed, deltas, ::ignoranceIsPermanent) }) return
        if (gate.move(deed, item, count, from, to)) return
        commits.committing(deed) { recorder.record(deed, deltas, ::ignoranceIsPermanent) }
    }

    override fun empty(deed: Deed, from: HolderId, to: HolderId) {
        if (after(from, to) { recorder.empty(deed, from, to) }) return
        if (deed.at == null && gate.empty(deed, from, to)) return
        commits.committing(deed) { recorder.empty(deed, from, to) }
    }

    override fun change(deed: Deed, deltas: List<HolderDelta>) {
        if (after(deltas) { recorder.record(deed, deltas, ::ignoranceIsPermanent) }) return
        if (gate.change(deed, deltas)) return
        commits.committing(deed) { recorder.record(deed, deltas, ::ignoranceIsPermanent) }
    }

    override fun craft(deed: Deed, ingredients: List<Ingredient>, product: Product, into: HolderId?) {
        commits.committing(deed) {
            recorder.craft(deed, ingredients, product)
            if (into != null) {
                recorder.book(deed, listOf(Flow(product.itemKey, product.quantity, product.holder, into, FlowKind.MOVE)))
                differ.adjust(into, product.itemKey, product.quantity.raw)
            }
        }
    }

    /**
     * A craft by a player, with everything else the same click did to their pockets.
     */
    public fun craft(deed: Deed, craft: PlayerCraft) {
        if (after(craft.player, craft.player) { crafts.record(deed, craft) }) return
        commits.committing(deed) { crafts.record(deed, craft) }
    }

    /**
     * Books [flows] as they are, when the caller knows better than the balancer.
     */
    public fun book(deed: Deed, flows: List<Flow>) {
        if (flows.isNotEmpty()) commits.committing(deed) { recorder.book(deed, flows) }
    }

    /**
     * [holder] really has [actual]: whatever the ledger does not know of is the world's.
     */
    public fun found(deed: Deed, holder: HolderId, actual: Map<ItemKey, Long>) {
        commits.committing(deed) { recorder.topUp(deed, holder, actual) }
    }

    /**
     * First look inside [holder] this session, before any click. [found] inside the click,
     * the stock sat in the taker's own transaction, and rolling the taker back burned it
     * instead of putting it back.
     */
    public fun opened(deed: Deed, holder: HolderId, totals: Map<ItemKey, Long>, baseline: Boolean = false) {
        if (differ.seeded(holder)) return
        if (baseline) differ.rebaseline(holder, totals)
        found(deed, holder, totals)
    }

    /**
     * Blocks are about to drop [releases]: what vanilla spawns next is theirs,
     * not minted out of nowhere.
     */
    public fun releasing(deed: Deed, releases: List<BlockRelease>): Unit = blockReleases.open(deed, releases)

    /**
     * [holder] is gone and what was [removed] from it falls out [at] this point.
     * Whatever else a [shared] one has is still there.
     */
    public fun dropping(
        deed: Deed,
        holder: HolderId,
        at: Place,
        removed: List<Fallen>,
        shared: Boolean = false,
        andThen: (suspend () -> Unit)? = null,
    ) {
        commits.committing(deed) {
            spills.release(
                deed = deed,
                holder = holder,
                at = at,
                removed = removed,
                shared = shared,
                andThen = andThen,
            )
        }
    }

    /**
     * [change] in a write of its own. [giver] had what it gave, whether the ledger
     * knows or not. If it [made] that itself, a rollback takes it out of the world.
     */
    public fun changeNow(deed: Deed, deltas: List<HolderDelta>, giver: HolderId? = null, made: Boolean = false) {
        if (!after(deltas) { spills.record(deed, deltas, giver, made) }) spills.recordAt(deed, deltas, giver, made)
    }

    /**
     * Whether somebody who gives in [deltas] still waits for what they give. [work] is
     * then queued behind it.
     */
    internal fun after(deltas: List<HolderDelta>, work: suspend () -> Unit): Boolean {
        if (blockReleases.isIdle) return false
        val [givers, takers] = deltas.partition { it.delta < 0L }
        return blockReleases.after(givers.map { it.holder }, takers.map { it.holder }, work)
    }

    /**
     * The shulker box [at] this place became [product] with everything that was in this [box].
     */
    public fun packedShulker(deed: Deed, at: BlockPos, product: ItemKey, box: Stock) {
        val contents = HolderId.Block(at)
        val placed = HolderId.PlacedBlock(at)
        val inside = box.totals()
        box.slots()?.let { layouts.capture(contents, it) }
        val pack: suspend () -> Unit = pack@{
            val _ = recorder.topUp(Deed(CauseKind.NATURAL, at = at, millis = deed.millis), contents, inside)
            if (ledger.totalsAt(contents).isEmpty()) return@pack
            val ingredients = listOf(contents, placed).flatMap { holder ->
                ledger.totalsAt(holder).map { [key, qty] -> Ingredient(holder, key, qty) }
            }
            recorder.craft(deed, ingredients, Product(placed, product, Quantity(1)))
        }
        if (!blockReleases.after(listOf(contents, placed), listOf(placed), pack)) commits.committing(deed, pack)
        // The next box here may be full again
        differ.forget(contents)
    }

    /**
     * [holder]'s contents were destroyed where they sat and nothing was dropped, e.g., a chest a
     * `WorldEdit` edit overwrote.
     */
    public fun destroyed(deed: Deed, holder: HolderId, present: Map<ItemKey, Long>) {
        if (present.isEmpty()) return
        commits.committing(deed) {
            val believed = ledger.totalsAt(holder).mapValues { it.value.raw }
            recorder.book(deed, destroyedFlows(holder, believed, present))
        }
        differ.forget(holder)
    }

    /**
     * A tool of [player] lost durability or got it back.
     */
    public fun worn(player: Pockets, itemKey: ItemKey, before: Int, after: Int) {
        val holder = player.holder
        if (ignored.holder(holder) || ignored.item(itemKey)) return
        val deed = Deed(CauseKind.WEAR, holder, player.at)
        commits.committing(deed) { wearCapture.record(deed, holder, itemKey, before, after) }
    }

    /**
     * Lots of a broken [holder] now live at [to]. Storage work: call from a coroutine,
     * never the event thread.
     */
    public suspend fun relocate(holder: HolderId, to: HolderId) {
        unit.atomically { ledger.relocate(holder, to) }
        differ.forget(to)
    }

    /**
     * Whether [holder] already has a snapshot, so [opened] has nothing to do:
     * skip reading its contents.
     */
    public fun seeded(holder: HolderId): Boolean = differ.seeded(holder)

    /**
     * Keeps the snapshot in step with a move booked by its event. Skip it and the next
     * read reports the move twice.
     */
    public fun adjust(holder: HolderId, itemKey: ItemKey, delta: Long): Unit = differ.adjust(holder, itemKey, delta)

    /**
     * [holder] is not watched any more.
     */
    public fun forget(holder: HolderId): Unit = differ.forget(holder)

    private fun after(from: HolderId, to: HolderId, work: suspend () -> Unit): Boolean =
        !blockReleases.isIdle && blockReleases.after(listOf(from), listOf(to), work)
}
