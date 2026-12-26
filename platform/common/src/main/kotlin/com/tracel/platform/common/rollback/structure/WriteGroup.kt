package com.tracel.platform.common.rollback.structure

import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.packed
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.structure.group.BlockFacts
import com.tracel.engine.rollback.structure.group.GroupLayout
import com.tracel.engine.rollback.structure.group.joined
import com.tracel.engine.rollback.structure.group.layoutOf
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.falls
import com.tracel.platform.common.rollback.block.isAir
import com.tracel.platform.common.rollback.block.standsAlone
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.paste.PalettePaste
import com.tracel.platform.common.rollback.paste.chunk.SectionDraft
import com.tracel.platform.common.rollback.world.LiveServer
import java.util.IdentityHashMap

/**
 * Steps of one place, sorted, with the sections they fill already built.
 */
public class WriteGroup internal constructor(
    internal val steps: List<StructureStep>,
    internal val layout: GroupLayout,
    internal val drafts: Map<PackedBlocks, List<SectionDraft>>,
)

internal object ShapeFacts : BlockFacts {
    override fun isEmpty(shape: BlockShape): Boolean = shape.isAir
    override fun standsAlone(shape: BlockShape): Boolean = shape.standsAlone
    override fun hasGravity(shape: BlockShape): Boolean = shape.falls
    override fun isSolid(shape: BlockShape): Boolean = BlockTrait.SOLID in shape.traits
    override fun isSnow(shape: BlockShape): Boolean = BlockTrait.SNOW in shape.traits
}

internal fun List<WriteGroup>.joined(): WriteGroup = singleOrNull() ?: WriteGroup(
    steps = Joined.of(map { it.steps }),
    layout = map { it.layout }.joined(),
    drafts = IdentityHashMap<PackedBlocks, List<SectionDraft>>().also { all -> for (group in this) all.putAll(group.drafts) },
)

internal fun writeGroupOf(server: LiveServer, steps: List<StructureStep>): WriteGroup {
    val layout = layoutOf(steps, ShapeFacts)
    val drafts = IdentityHashMap<PackedBlocks, List<SectionDraft>>()
    var paste: PalettePaste? = null
    for (tile in layout.standalone.packed() + layout.cleared.packed()) {
        val open = paste ?: server.world(tile.world)?.let(PalettePaste::tryOpen) ?: break
        paste = open
        val built = open.draft(tile, open.runStates(tile))
        if (built.isNotEmpty()) drafts[tile] = built
    }
    return WriteGroup(steps, layout, drafts)
}
