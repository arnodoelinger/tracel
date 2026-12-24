package com.tracel.platform.paper.bukkit.rollback.structure.block.check

import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.rollback.structure.group.BlockFacts
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits.Trait

/**
 * What a group's order asks of a block, answered from its traits.
 */
internal object ShapeFacts : BlockFacts {
    override fun isEmpty(shape: BlockShape): Boolean = shape.isAir()

    override fun standsAlone(shape: BlockShape): Boolean = Trait.STANDS_ALONE in ShapeTraits.of(shape)

    override fun hasGravity(shape: BlockShape): Boolean = Trait.GRAVITY in ShapeTraits.of(shape)

    override fun isSolid(shape: BlockShape): Boolean = Trait.SOLID in ShapeTraits.of(shape)

    override fun isSnow(shape: BlockShape): Boolean = Trait.SNOW in ShapeTraits.of(shape)
}
