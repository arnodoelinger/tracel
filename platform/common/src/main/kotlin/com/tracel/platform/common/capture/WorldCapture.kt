package com.tracel.platform.common.capture

import com.tracel.engine.capture.CaptureGate
import com.tracel.engine.capture.Deed
import com.tracel.engine.capture.world.EntityCaptureQueue
import com.tracel.engine.capture.world.WorldRecorder
import com.tracel.engine.log.WorldLog
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.EmptyCells
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockEdits
import com.tracel.engine.model.world.entity.EntityChange
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.config.LoggingSettings
import com.tracel.platform.common.util.geometry.Place

/**
 * Takes what changed in the world, already read, to the world log.
 *
 * [logging] answers for one world. Nothing is taken while a rollback writes,
 * or of what the config leaves out.
 */
public class WorldCapture(
    private val logging: (WorldId) -> LoggingSettings,
    private val worldLog: WorldLog,
    private val selfManagedWorld: SelfManagedWorldGuard,
    private val ignored: Ignored,
    private val recorder: WorldRecorder,
    private val entities: EntityCaptureQueue,
    private val pending: PendingCaptures,
    private val gate: CaptureGate,
) {
    public val restoring: Boolean get() = selfManagedWorld.isRestoring

    /**
     * Whether blocks of [world] are to be written now.
     */
    public fun takesBlocks(world: WorldId): Boolean = !restoring && logging(world).blocks

    /**
     * Whether what changes in [world] for no known reason is to be written.
     */
    public fun takesUnseen(world: WorldId): Boolean = logging(world).unseen

    /**
     * Records one batch of cell changes. Identical before / after is not a change.
     *
     * Plain blocks go on the 24-byte ring; signs and tile extras do not fit a slot,
     * wait beside the ring behind a marker and drain in turn.
     */
    public fun edits(
        action: ActionKind,
        cause: CauseKind,
        causedBy: HolderId?,
        world: WorldId,
        edits: List<BlockEdit>,
        epochMillis: Long = System.currentTimeMillis(),
    ) {
        if (!takesBlocks(world)) return
        if (causedBy != null && ignored.holder(causedBy)) return
        val real = edits.filter { it.before != it.after && !ignored.edit(it) }
        if (real.isEmpty()) return

        if (real.none { (val before, val after) -> before.extras != null || after.extras != null }) {
            if (gate.blocks(Deed(cause, causedBy, millis = epochMillis), action, world, real)) return
        }
        val batch = BlockEdits(action, cause, causedBy, epochMillis, real)
        if (gate.parkedBlocks(batch)) return

        pending.write { recorder.record(batch) }
    }

    /**
     * Records an entity that appeared, changed or vanished.
     */
    public fun entity(change: EntityChange) {
        if (restoring || !logging(change.at.world).entities) return
        if (change.causedBy?.let(ignored::holder) == true) return
        val _ = entities.offer(change)
    }

    /**
     * Where the edits of [epochMillis] spread from: an explosion's centre. History keeps
     * the edits; this lets it keep them smaller.
     */
    public fun burst(from: Place, epochMillis: Long) {
        if (restoring) return
        pending.write {
            worldLog.noteBurst(
                world = from.world,
                epochMillis = epochMillis,
                x = from.x,
                y = from.y,
                z = from.z,
            )
        }
    }

    /**
     * Which cells of the 16-cubes around [blocks], all of [world], were empty just
     * before the edits of [epochMillis]: a blast's rays cross them breaking nothing,
     * and history knowing so keeps the crater smaller.
     *
     * [chunkOf] is asked now, while the blocks still stand, for a copy of a chunk or
     * `null`; the bits are worked out off the game's thread.
     */
    public fun emptyAround(
        world: WorldId,
        epochMillis: Long,
        blocks: List<BlockPos>,
        chunkOf: (chunkX: Int, chunkZ: Int) -> ChunkCopy?,
    ) {
        if (restoring || blocks.isEmpty()) return
        val cubes = blocks.mapTo(HashSet()) { (val x, val y, val z) -> Triple(x shr 4, y shr 4, z shr 4) }
        cubes.removeIf { [cx, cy, cz] -> !worldLog.wantsEmpty(world, epochMillis, cx shl 4, cy shl 4, cz shl 4) }
        if (cubes.isEmpty()) return
        val chunks = cubes.mapTo(HashSet()) { [cx, _, cz] -> cx to cz }.associateWith { [cx, cz] -> chunkOf(cx, cz) }
        pending.write {
            val out = cubes.mapNotNull { [cx, cy, cz] -> chunks[cx to cz]?.let { emptyCells(it, cx, cy, cz) } }
            if (out.isNotEmpty()) worldLog.noteEmpty(world, epochMillis, out)
        }
    }

    private fun emptyCells(chunk: ChunkCopy, cx: Int, cy: Int, cz: Int): EmptyCells {
        val bits = LongArray(EmptyCells.CELLS / 64)
        for (i in 0 until EmptyCells.CELLS) {
            if (chunk.isEmpty(i and 15, (cy shl 4) + (i shr 8), (i shr 4) and 15)) {
                bits[i ushr 6] = bits[i ushr 6] or (1L shl (i and 63))
            }
        }
        return EmptyCells(cx shl 4, cy shl 4, cz shl 4, bits)
    }
}

/**
 * The blocks of a chunk as they were when it was copied.
 */
public fun interface ChunkCopy {
    /**
     * Whether nothing stood at [y] in the column [x], [z] of the chunk.
     *
     * Nothing stands out of the world.
     */
    public fun isEmpty(x: Int, y: Int, z: Int): Boolean
}
