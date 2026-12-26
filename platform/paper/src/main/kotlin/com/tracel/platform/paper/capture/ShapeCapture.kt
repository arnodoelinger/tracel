package com.tracel.platform.paper.capture

import com.tracel.annotations.RunsOn
import com.tracel.annotations.ThreadContext
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityChange
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.capture.ChunkCopy
import com.tracel.platform.common.capture.WorldCapture
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.tick.GameClock
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.util.geometry.regionKey
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.shadow.UnseenChanges
import com.tracel.platform.paper.bukkit.world.toPlace
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.data.BlockData
import java.util.concurrent.ConcurrentHashMap

private const val TOLD_TICKS = 2L

/**
 * How a listener writes the world log.
 *
 * Shape is what occupies a cell or entity UUID: block data, facing, tile / entity `NBT` with
 * cargo stripped. It is not items. A chest placed is a shape change (air -> chest); the
 * stacks that go into it are [MaterialCapture] and the other log.
 */
class ShapeCapture internal constructor(
    internal val writes: WorldCapture,
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val unseen: UnseenChanges?,
    private val pending: PaperCaptures,
) {
    private val flows = ConcurrentHashMap<Any, FlowBatch>()
    private val flowing = ConcurrentHashMap<BlockPos, FlowBatch>()
    private val told = tickMap<BlockPos, BlockEdit>(TOLD_TICKS)

    val restoring: Boolean get() = writes.restoring

    /**
     * Records a batch of already-snapshotted cell changes.
     *
     * A cell a fluid batch is still waiting to read is reported from where that batch first saw it,
     * see [throughPendingFlow].
     */
    fun edits(
        action: ActionKind,
        cause: CauseKind,
        causedBy: HolderId?,
        world: WorldId,
        edits: List<BlockEdit>,
        epochMillis: Long = System.currentTimeMillis(),
    ) {
        unseen?.let { unseen -> for (edit in edits) unseen.explain(edit.at) }
        if (!writes.takesBlocks(world)) return
        val news = if (causedBy != null) edits.filter(::isNews) else edits
        writes.edits(
            action = action,
            cause = cause,
            causedBy = causedBy,
            world = world,
            edits = if (flowing.isEmpty()) news else news.map(::throughPendingFlow),
            epochMillis = epochMillis,
        )
    }

    /**
     * Where the edits of [epochMillis] spread from: an explosion's centre.
     */
    fun burst(from: Location, epochMillis: Long) {
        from.toPlace()?.let { writes.burst(it, epochMillis) }
    }

    /**
     * Which cells around [blocks] were empty just before the edits of [epochMillis]. Only of chunks this region owns.
     */
    fun emptyAround(epochMillis: Long, blocks: List<Block>) {
        val world = blocks.firstOrNull()?.world ?: return
        val height = world.minHeight..<world.maxHeight
        writes.emptyAround(WorldId(world.uid), epochMillis, blocks.map(Block::toBlockPos)) { chunkX, chunkZ ->
            if (!Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ) || !world.isChunkLoaded(chunkX, chunkZ)) return@emptyAround null
            val copy = runCatching { world.getChunkAt(chunkX, chunkZ).getChunkSnapshot(false, false, false) }.getOrNull()
            copy?.let { ChunkCopy { x, y, z -> y !in height || it.getBlockType(x, y, z).isAir } }
        }
    }

    /**
     * One cell whose [before] and [after] shapes are already known.
     */
    fun edit(
        block: Block,
        before: BlockShape,
        after: BlockShape,
        action: ActionKind = ActionKind.BLOCK_CHANGE,
        cause: CauseKind = CauseKind.NATURAL,
        causedBy: HolderId? = null,
        epochMillis: Long = System.currentTimeMillis(),
    ) = edits(
        action, cause, causedBy, WorldId(block.world.uid),
        listOf(BlockEdit(block.toBlockPos(), before, after)), epochMillis,
    )

    /**
     * This cell is about to be empty: current shape -> air.
     *
     * Call while the block is still there.
     */
    fun removed(block: Block, cause: CauseKind = CauseKind.NATURAL, causedBy: HolderId? = null) =
        edit(block, block.toShape(), AIR, ActionKind.BLOCK_BREAK, cause, causedBy)

    /**
     * This cell is becoming [newState]: current shape -> that state's shape.
     */
    fun became(
        block: Block,
        newState: BlockState,
        cause: CauseKind = CauseKind.NATURAL,
        causedBy: HolderId? = null,
    ) = edit(block, block.toShape(), newState.toShape(), ActionKind.BLOCK_CHANGE, cause, causedBy)

    /**
     * The event fired too early to know the final shape. Snapshot [blocks] now, read them
     * again after [delayTicks], and log the difference.
     *
     * The delayed tick runs after [restoring] is already false, so skip scheduling during
     * restore or rollback logs itself.
     *
     * Those of [gone] still stand, but their end is already logged.
     *
     * `Folia`: one region cannot read another — group by chunk. Owe pending captures from
     * schedule until that run: the world has moved and the log has not.
     */
    fun reread(
        action: ActionKind,
        cause: CauseKind,
        causedBy: HolderId?,
        blocks: List<Block>,
        delayTicks: Long = 1L,
        gone: Set<Block> = emptySet(),
        keep: (BlockEdit) -> Boolean = { true },
    ) {
        if (restoring) return
        if (blocks.isEmpty()) return
        val epochMillis = System.currentTimeMillis()
        val readTick = GameClock.now()
        val initialCache = HashMap<BlockData, BlockShape>(blocks.size.coerceAtMost(1024))
        val snapshots = blocks.map { Triple(it, it.toBlockPos(), if (it in gone) AIR else it.toShape(initialCache)) }
        unseen?.let { unseen -> for (s in snapshots) unseen.explain(s.second) }
        for ([_, group] in snapshots.groupBy { it.second.regionKey() }) {
            val world = group.first().second.world
            pending.later(group.first().first.location, delayTicks.coerceAtLeast(1L)) {
                val afterCache = HashMap<BlockData, BlockShape>(group.size.coerceAtMost(256))
                edits(
                    action,
                    cause,
                    causedBy,
                    world,
                    group.filter { !selfManagedWorld.wroteSince(it.second, readTick) }
                        .map { [block, at, shape] ->
                            BlockEdit(at, shape, block.toShape(afterCache))
                        }.filter(keep),
                    epochMillis,
                )
            }
        }
    }

    /**
     * [reread] for fluid flow and fluid level changes, one task per chunk per tick instead of one
     * per event: an ocean draining fires tens of thousands a second, each with its own scheduled task.
     * A cell keeps the shape it had when its first event fired, and is read once, a tick later, for
     * where all of that tick's flowing left it.
     *
     * It was made as one batch per region and tick, so whoever the flow is put down to: a cell the
     * player's water and the world's both reached in one tick sat in two batches, and the second one's
     * look at it — water already — wiped out the first one's air -> water. The cell keeps the first event's
     * attribution.
     *
     * Region thread of [block] only, which is also the only thread the batch's task runs on.
     */
    @RunsOn(ThreadContext.REGION)
    fun flowed(block: Block, cause: CauseKind, causedBy: HolderId?) {
        if (restoring) return
        val at = block.toBlockPos()
        unseen?.explain(at)
        val key = at.regionKey()
        var batch = flows[key]
        if (batch == null) {
            val fresh = FlowBatch(at.world, System.currentTimeMillis())
            flows[key] = fresh
            batch = fresh
            pending.later(block.location) {
                flows.remove(key, fresh)
                for (pos in fresh.cells.keys) flowing.remove(pos, fresh)
                val byWhom = LinkedHashMap<Pair<CauseKind, HolderId?>, MutableList<BlockEdit>>()
                for ([pos, cell] in fresh.cells) {
                    if (selfManagedWorld.wroteSince(pos, cell.readTick)) continue
                    byWhom.getOrPut(cell.cause to cell.causedBy) { ArrayList() } +=
                        BlockEdit(pos, cell.shape, cell.block.toShape())
                }
                for ([who, changed] in byWhom) {
                    edits(ActionKind.BLOCK_CHANGE, who.first, who.second, fresh.world, changed, fresh.epochMillis)
                }
            }
        }
        val first = FlowCell(block, block.toShape(), System.nanoTime(), cause, causedBy)
        if (batch.cells.putIfAbsent(at, first) == null) flowing[at] = batch
    }

    /**
     * An entity appeared, changed pose, or vanished.
     */
    fun entity(change: EntityChange) = writes.entity(change)

    // Two events may tell of one change: a stripped log is both changed by the player and placed
    private fun isNews(edit: BlockEdit): Boolean {
        if (told[edit.at] == edit) return false
        told.put(edit.at, edit)
        return true
    }

    private class FlowCell(
        val block: Block,
        val shape: BlockShape,
        val readTick: Long,
        val cause: CauseKind,
        val causedBy: HolderId?,
    )

    private class FlowBatch(val world: WorldId, val epochMillis: Long) {
        val cells = ConcurrentHashMap<BlockPos, FlowCell>()
    }

    private fun throughPendingFlow(edit: BlockEdit): BlockEdit {
        val batch = flowing[edit.at] ?: return edit
        var before = edit.before
        batch.cells.computeIfPresent(edit.at) { _, cell ->
            before = cell.shape
            FlowCell(cell.block, edit.after, System.nanoTime(), cell.cause, cell.causedBy)
        }
        return if (before == edit.before) edit else edit.copy(before = before)
    }
}
