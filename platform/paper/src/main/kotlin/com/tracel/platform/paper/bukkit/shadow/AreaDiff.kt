package com.tracel.platform.paper.bukkit.shadow

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.shadow.chunk.SectionHandles
import com.tracel.platform.common.shadow.chunk.SectionShadow
import com.tracel.platform.paper.bukkit.server.ServerStates
import org.bukkit.Bukkit
import org.bukkit.World

/**
 * Before and after of an area nobody can name the cells of in advance,
 * such as what `/place` will build.
 */
internal object AreaDiff {
    private val handles by lazy { runCatching { SectionHandles() }.getOrNull() }

    /**
     * Copies the loaded chunks this thread owns within [radius] of chunk [cx], [cz].
     * The returned step says which of their cells are different by then.
     */
    fun of(world: World, cx: Int, cz: Int, radius: Int): () -> List<BlockEdit> {
        val handles = handles ?: return { emptyList() }
        val copies = ArrayList<ChunkShadow>()
        for (x in cx - radius..cx + radius) for (z in cz - radius..cz + radius) {
            if (!Bukkit.isOwnedByCurrentRegion(world, x, z)) continue
            val live = handles.chunk(ServerStates.levelOf(world), x, z) ?: continue
            val sections = handles.sections(live)
            copies += ChunkShadow(
                world.uid, x, z, handles.minSectionY(live),
                Array(sections.size) { i -> sections[i]?.let { SectionShadow.of(handles, it) } },
            )
        }
        val id = WorldId(world.uid)
        return {
            copies.flatMap { copy ->
                val live = handles.chunk(ServerStates.levelOf(world), copy.x, copy.z) ?: return@flatMap emptyList()
                copy.look(handles, live) { _, _ -> false }
                copy.settle().map { it.edit(id, copy.x, copy.z) }
            }
        }
    }
}

/**
 * This cell of chunk [x], [z] as history writes it.
 */
internal fun ChunkShadow.Suspect.edit(world: WorldId, x: Int, z: Int): BlockEdit = BlockEdit(
    BlockPos(world, (x shl 4) or (index and 15), (sectionY shl 4) or (index ushr 8), (z shl 4) or ((index ushr 4) and 15)),
    BlockShape(BlockDataKey(was)),
    BlockShape(BlockDataKey(now)),
)
