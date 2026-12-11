package com.tracel.plugin.capture

import com.tracel.annotations.Unstable
import com.tracel.engine.capture.world.EntityChange
import com.tracel.engine.world.edit.BlockEdit
import com.tracel.engine.world.edit.BlockEdits
import com.tracel.engine.world.edit.EmptyCells
import com.tracel.model.cause.CauseKind
import com.tracel.model.holder.HolderId
import com.tracel.model.world.ActionKind
import com.tracel.model.world.BlockPos
import com.tracel.model.world.WorldId
import com.tracel.model.world.block.BlockShape
import com.tracel.plugin.cartridges.common.AIR
import com.tracel.plugin.bukkit.bridge.block.toBlockPos
import com.tracel.plugin.bukkit.bridge.block.toShape
import com.tracel.plugin.services.TracelServices
import com.tracel.plugin.util.concurrent.GameClock
import com.tracel.plugin.util.geometry.regionKey
import kotlinx.coroutines.launch
import org.bukkit.Bukkit
import org.bukkit.ChunkSnapshot
import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.block.BlockState
import org.bukkit.block.data.BlockData
import java.util.concurrent.ConcurrentHashMap

/**
 * How a listener writes the world log.
 *
 * Shape is what occupies a cell or entity UUID: block data, facing, tile / entity `NBT` with
 * cargo stripped. It is not items. A chest placed is a shape change (air -> chest); the
 * stacks that go into it are [MaterialCapture] and the other log.
 */
class ShapeCapture internal constructor(private val services: TracelServices) {
    private val flows = ConcurrentHashMap<Any, FlowBatch>()
    private val pending = ConcurrentHashMap<BlockPos, FlowBatch>()

    val restoring: Boolean get() = services.listeners.selfManagedWorld.isRestoring

    /**
     * Record a batch of already-snapshotted cell changes.
     *
     * Identical before / after is not a change. A cell a fluid batch is still waiting to read is
     * reported from where that batch first saw it, see [throughPendingFlow]. Plain blocks go on the
     * 24-byte ring; signs and tile extras do not fit a slot, wait beside the ring behind a marker and
     * drain in turn.
     */
    fun edits(
        action: ActionKind,
        cause: CauseKind,
        causedBy: HolderId?,
        world: WorldId,
        edits: List<BlockEdit>,
        epochMillis: Long = System.currentTimeMillis(),
    ) {
        services.capturing.unseen?.let { unseen -> for (edit in edits) unseen.explain(edit.at) }
        if (restoring) return

        val seen = if (pending.isEmpty()) edits else edits.map(::throughPendingFlow)
        val real = seen.filter { (val before, val after) -> before != after }
        if (real.isEmpty()) return

        if (real.none { (val before, val after) -> before.extras != null || after.extras != null }) {
            if (services.gate.blocks(cause, action, causedBy, epochMillis, world, real)) return
        }
        val batch = BlockEdits(action, cause, causedBy, epochMillis, real)
        if (services.gate.parkedBlocks(batch)) return

        val ticket = services.capturing.pendingCaptures.owed()
        services.scope.launch {
            services.atomically { services.capturing.worldCapture.record(batch) }
        }.invokeOnCompletion { services.capturing.pendingCaptures.done(ticket) }
    }

    /**
     * Where the edits of [epochMillis] in [world] spread from: an explosion's centre. History keeps the edits;
     * this lets it keep them smaller.
     */
    fun burst(world: WorldId, epochMillis: Long, at: Location) {
        if (restoring) return
        val ticket = services.capturing.pendingCaptures.owed()
        services.scope.launch {
            services.atomically { services.capturing.worldCapture.recordBurst(world, epochMillis, at.x, at.y, at.z) }
        }.invokeOnCompletion { services.capturing.pendingCaptures.done(ticket) }
    }

    /**
     * Which cells of the 16-cubes around [blocks] were empty just before the edits of [epochMillis]: a blast's rays
     * cross them breaking nothing, and history knowing so keeps the crater smaller.
     *
     * Reads chunk snapshots now, while the blocks still stand, and only of chunks this region owns; the bits are
     * worked out off the region thread.
     */
    fun emptyAround(world: WorldId, epochMillis: Long, blocks: List<Block>) {
        if (restoring || blocks.isEmpty()) return
        val bukkitWorld = blocks.first().world
        val cubes = HashSet<Triple<Int, Int, Int>>()
        val capture = services.capturing.worldCapture
        for (b in blocks) cubes += Triple(b.x shr 4, b.y shr 4, b.z shr 4)
        cubes.removeIf { [cx, cy, cz] -> !capture.wantsEmpty(world, epochMillis, cx shl 4, cy shl 4, cz shl 4) }
        if (cubes.isEmpty()) return
        val snapshots = HashMap<Pair<Int, Int>, ChunkSnapshot>()
        for ([cx, _, cz] in cubes) {
            val key = cx to cz
            if (key in snapshots) continue
            if (!Bukkit.isOwnedByCurrentRegion(bukkitWorld, cx, cz) || !bukkitWorld.isChunkLoaded(cx, cz)) continue
            runCatching { bukkitWorld.getChunkAt(cx, cz).getChunkSnapshot(false, false, false) }.getOrNull()
                ?.let { snapshots[key] = it }
        }
        if (snapshots.isEmpty()) return
        val minY = bukkitWorld.minHeight
        val maxY = bukkitWorld.maxHeight
        val ticket = services.capturing.pendingCaptures.owed()
        services.scope.launch {
            val out = ArrayList<EmptyCells>(cubes.size)
            for ([cx, cy, cz] in cubes) {
                val snapshot = snapshots[cx to cz] ?: continue
                val bits = LongArray(EmptyCells.CELLS / 64)
                for (i in 0 until EmptyCells.CELLS) {
                    val y = (cy shl 4) + (i shr 8)
                    val empty = y !in minY..<maxY || snapshot.getBlockType(i and 15, y, (i shr 4) and 15).isAir
                    if (empty) bits[i ushr 6] = bits[i ushr 6] or (1L shl (i and 63))
                }
                out += EmptyCells(cx shl 4, cy shl 4, cz shl 4, bits)
            }
            services.atomically { services.capturing.worldCapture.recordEmpty(world, epochMillis, out) }
        }.invokeOnCompletion { services.capturing.pendingCaptures.done(ticket) }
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
     * `Folia`: one region cannot read another — group by chunk. Owe pending captures from
     * schedule until that run: the world has moved and the log has not.
     */
    fun reread(
        action: ActionKind,
        cause: CauseKind,
        causedBy: HolderId?,
        blocks: List<Block>,
        delayTicks: Long = 1L,
        keep: (BlockEdit) -> Boolean = { true },
    ) {
        if (restoring) return
        if (blocks.isEmpty()) return
        val epochMillis = System.currentTimeMillis()
        val readTick = GameClock.now()
        val initialCache = HashMap<BlockData, BlockShape>(blocks.size.coerceAtMost(1024))
        val snapshots = blocks.map { Triple(it, it.toBlockPos(), it.toShape(initialCache)) }
        services.capturing.unseen?.let { unseen -> for (s in snapshots) unseen.explain(s.second) }
        for ([_, group] in snapshots.groupBy { it.second.regionKey() }) {
            val world = group.first().second.world
            val ticket = services.capturing.pendingCaptures.owed()
            Bukkit.getRegionScheduler().runDelayed(services.plugin, group.first().first.location, {
                try {
                    val afterCache = HashMap<BlockData, BlockShape>(group.size.coerceAtMost(256))
                    edits(
                        action,
                        cause,
                        causedBy,
                        world,
                        group.filter { !services.listeners.selfManagedWorld.wroteSince(it.second, readTick) }
                            .map { [block, at, shape] ->
                                BlockEdit(at, shape, block.toShape(afterCache))
                            }.filter(keep),
                        epochMillis,
                    )
                } finally {
                    services.capturing.pendingCaptures.done(ticket)
                }
            }, delayTicks.coerceAtLeast(1L))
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
    fun flowed(block: Block, cause: CauseKind, causedBy: HolderId?) {
        if (restoring) return
        val at = block.toBlockPos()
        services.capturing.unseen?.explain(at)
        val key = at.regionKey()
        var batch = flows[key]
        if (batch == null) {
            val fresh = FlowBatch(at.world, System.currentTimeMillis())
            flows[key] = fresh
            batch = fresh
            val ticket = services.capturing.pendingCaptures.owed()
            Bukkit.getRegionScheduler().runDelayed(services.plugin, block.location, {
                try {
                    flows.remove(key, fresh)
                    for (pos in fresh.cells.keys) pending.remove(pos, fresh)
                    val byWhom = LinkedHashMap<Pair<CauseKind, HolderId?>, MutableList<BlockEdit>>()
                    for ([pos, cell] in fresh.cells) {
                        if (services.listeners.selfManagedWorld.wroteSince(pos, cell.readTick)) continue
                        byWhom.getOrPut(cell.cause to cell.causedBy) { ArrayList() } +=
                            BlockEdit(pos, cell.shape, cell.block.toShape())
                    }
                    for ([who, changed] in byWhom) {
                        edits(ActionKind.BLOCK_CHANGE, who.first, who.second, fresh.world, changed, fresh.epochMillis)
                    }
                } finally {
                    services.capturing.pendingCaptures.done(ticket)
                }
            }, 1L)
        }
        val first = FlowCell(block, block.toShape(), System.nanoTime(), cause, causedBy)
        if (batch.cells.putIfAbsent(at, first) == null) pending[at] = batch
    }

    /**
     * An entity appeared, changed pose, or vanished. Same restore skip as blocks.
     */
    fun entity(change: EntityChange) {
        if (restoring) return
        services.capturing.entityCapture.offer(change)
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
        val batch = pending[edit.at] ?: return edit
        var before = edit.before
        batch.cells.computeIfPresent(edit.at) { _, cell ->
            before = cell.shape
            FlowCell(cell.block, edit.after, System.nanoTime(), cell.cause, cell.causedBy)
        }
        return if (before == edit.before) edit else edit.copy(before = before)
    }
}
