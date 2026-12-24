package com.tracel.platform.paper.bukkit.rollback.structure

import com.tracel.engine.model.rollback.Joined
import com.tracel.engine.model.rollback.PackedBlocks
import com.tracel.engine.model.rollback.StructureStep
import com.tracel.engine.model.rollback.packed
import com.tracel.engine.rollback.structure.group.GroupLayout
import com.tracel.engine.rollback.structure.group.joined
import com.tracel.engine.rollback.structure.group.layoutOf
import com.tracel.platform.paper.bukkit.rollback.structure.block.PalettePaste
import com.tracel.platform.paper.bukkit.rollback.structure.block.SectionDraft
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeFacts
import com.tracel.platform.paper.bukkit.rollback.structure.block.write.runStates
import com.tracel.platform.paper.bukkit.world.worldOf
import java.util.IdentityHashMap

/**
 * Steps of one place, sorted, with the sections they fill already built.
 */
class WriteGroup internal constructor(
    internal val steps: List<StructureStep>,
    internal val layout: GroupLayout,
    internal val drafts: Map<PackedBlocks, List<SectionDraft>>,
)

internal fun List<WriteGroup>.joined(): WriteGroup = singleOrNull() ?: WriteGroup(
    steps = Joined.of(map { it.steps }),
    layout = map { it.layout }.joined(),
    drafts = IdentityHashMap<PackedBlocks, List<SectionDraft>>().also { all -> for (group in this) all.putAll(group.drafts) },
)

internal fun writeGroupOf(steps: List<StructureStep>): WriteGroup {
    val layout = layoutOf(steps, ShapeFacts)
    val drafts = IdentityHashMap<PackedBlocks, List<SectionDraft>>()
    var paste: PalettePaste? = null
    for (tile in layout.standalone.packed() + layout.cleared.packed()) {
        val open = paste ?: worldOf(tile.world)?.let(PalettePaste::tryOpen) ?: break
        paste = open
        val built = open.draft(tile, open.runStates(tile))
        if (built.isNotEmpty()) drafts[tile] = built
    }
    return WriteGroup(steps, layout, drafts)
}
