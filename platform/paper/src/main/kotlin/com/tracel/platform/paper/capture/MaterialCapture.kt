package com.tracel.platform.paper.capture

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
import com.tracel.engine.store.ContainerSlotLog
import com.tracel.platform.common.capture.Ignored
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.bridge.block.toPlacedBlockId
import com.tracel.platform.paper.bukkit.bridge.entity.toBlockPos
import com.tracel.platform.paper.bukkit.item.toItemKey
import com.tracel.platform.paper.listener.support.drop.BlockRelease
import com.tracel.platform.paper.listener.support.drop.BlockReleaseQueue
import com.tracel.platform.paper.listener.support.drop.TrackedDrops
import com.tracel.platform.paper.listener.support.flow.destroyedFlows
import com.tracel.platform.paper.listener.support.flow.ignoranceIsPermanent
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import kotlinx.coroutines.CoroutineScope

/**
 * Items, on their way to the ledger.
 *
 * The usual way is the ring. What the ring has no room for goes through [commits], a queue of its own:
 * events about one holder that must stay in order have to take the same way.
 */
class MaterialCapture internal constructor(
    scope: CoroutineScope,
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
    private val drops: TrackedDrops,
) : CaptureFeature {
    private val commits = CommitQueue(
        scope = scope,
        unit = unit,
        pending = pending,
    )
    private val crafts = CraftRecorder(recorder, differ, wear, ::ignoranceIsPermanent)
    internal val layouts = SlotLayouts(containerSlots, commits)
    internal val reads = InventoryReads(
        differ = differ,
        pending = pending,
        ledger = ledger,
        recorder = recorder,
        commits = commits,
        layouts = layouts,
        capture = this,
    )
    internal val automation = AutomationSettle(
        differ = differ,
        recorder = recorder,
        pending = pending,
        capture = this,
        commits = commits,
    )

    override fun move(deed: Deed, item: ItemKey, count: Long, from: HolderId, to: HolderId) {
        if (blockReleases.afterRelease(deed, item, count, from, to)) return
        if (gate.move(deed, item, count, from, to)) return
        val deltas = listOf(HolderDelta(from, item, -count), HolderDelta(to, item, count))
        commits.committing(deed) { recorder.record(deed, deltas, ::ignoranceIsPermanent) }
    }

    override fun empty(deed: Deed, from: HolderId, to: HolderId) {
        if (deed.at == null && gate.empty(deed, from, to)) return
        commits.committing(deed) { recorder.empty(deed, from, to) }
    }

    override fun change(deed: Deed, deltas: List<HolderDelta>) {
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
    fun craft(deed: Deed, craft: PlayerCraft) = commits.committing(deed) { crafts.record(deed, craft) }

    /**
     * Books [flows] as they are, when the caller knows better than the balancer.
     */
    fun book(deed: Deed, flows: List<Flow>) {
        if (flows.isNotEmpty()) commits.committing(deed) { recorder.book(deed, flows) }
    }

    /**
     * [holder] really has [actual]: whatever the ledger does not know of is the world's.
     */
    fun found(deed: Deed, holder: HolderId, actual: Map<ItemKey, Long>) {
        commits.committing(deed) { recorder.topUp(deed, holder, actual) }
    }

    /**
     * First look inside [holder] this session, before any click. [found] inside the click, the stock sat in the
     * taker's own transaction, and rolling the taker back burned it instead of putting it back.
     */
    fun opened(deed: Deed, holder: HolderId, totals: Map<ItemKey, Long>, baseline: Boolean = false) {
        if (differ.seeded(holder)) return
        if (baseline) differ.rebaseline(holder, totals)
        found(deed, holder, totals)
    }

    /**
     * Blocks are about to drop [releases]: what vanilla spawns next is theirs, not minted out of nowhere.
     */
    fun releasing(deed: Deed, releases: List<BlockRelease>) = blockReleases.open(deed, releases)

    /**
     * [holder] is gone and its contents fall out at [at].
     */
    fun dropping(
        deed: Deed,
        holder: HolderId,
        at: Location,
        removed: List<ItemStack>? = null,
        andThen: (suspend () -> Unit)? = null,
    ) = drops.release(deed, holder, at, removed, andThen)

    /**
     * [change] in a write of its own. [giver] had what it gave, whether the ledger knows or not.
     */
    fun changeNow(deed: Deed, deltas: List<HolderDelta>, giver: HolderId? = null) = drops.recordAt(deed, deltas, giver)

    /**
     * [block] became [drop] with everything it had inside.
     */
    fun packedShulker(deed: Deed, block: Block, drop: ItemStack) {
        val product = drop.toItemKey()
        val contents = block.toHolderId()
        val placed = block.toPlacedBlockId()
        commits.committing(deed) {
            if (ledger.totalsAt(contents).isEmpty()) return@committing
            val ingredients = listOf(contents, placed).flatMap { holder ->
                ledger.totalsAt(holder).map { [key, qty] -> Ingredient(holder, key, qty) }
            }
            recorder.craft(deed, ingredients, Product(placed, product, Quantity(1)))
        }
    }

    /**
     * [holder]'s contents were destroyed where they sat and nothing was dropped, e.g., a chest a
     * `WorldEdit` edit overwrote.
     */
    fun destroyed(deed: Deed, holder: HolderId, present: Map<ItemKey, Long>) {
        if (present.isEmpty()) return
        commits.committing(deed) {
            val believed = ledger.totalsAt(holder).mapValues { it.value.raw }
            recorder.book(deed, destroyedFlows(holder, believed, present))
        }
        differ.forget(holder)
    }

    /**
     * A tool lost or regained durability.
     */
    fun worn(player: Player, stack: ItemStack, before: Int, after: Int) {
        val holder = HolderId.Player(player.uniqueId)
        val itemKey = stack.toItemKey()
        if (ignored.holder(holder) || ignored.item(itemKey)) return
        val deed = Deed(CauseKind.WEAR, holder, player.toBlockPos())
        commits.committing(deed) { wearCapture.record(deed, holder, itemKey, before, after) }
    }

    /**
     * Lots of a broken [holder] now live at [to]. Storage work: call from a coroutine, never the event thread.
     */
    suspend fun relocate(holder: HolderId, to: HolderId) {
        unit.atomically { ledger.relocate(holder, to) }
        differ.forget(to)
    }

    /**
     * Whether [holder] already has a snapshot, so [opened] has nothing to do: skip reading its contents.
     */
    fun seeded(holder: HolderId): Boolean = differ.seeded(holder)

    /**
     * Keeps the snapshot in step with a move booked by its event. Skip it and the next read reports the move twice.
     */
    fun adjust(holder: HolderId, itemKey: ItemKey, delta: Long) = differ.adjust(holder, itemKey, delta)

    /**
     * [holder] is not watched any more.
     */
    fun forget(holder: HolderId) = differ.forget(holder)
}
