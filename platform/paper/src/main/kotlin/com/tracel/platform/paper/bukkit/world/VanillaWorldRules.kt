package com.tracel.platform.paper.bukkit.world

import com.tracel.engine.rollback.structure.WorldRules
import com.tracel.model.world.block.BlockShape
import com.tracel.model.world.entity.EntityShape
import com.tracel.platform.paper.cartridges.common.isAirLike
import com.tracel.platform.paper.cartridges.entity.FALLING_BLOCK_SUFFIX
import com.tracel.platform.paper.cartridges.entity.HangingEntity

/**
 * What the structure planner has to know about the vanilla world.
 */
internal object VanillaWorldRules : WorldRules {
    override fun isEmpty(shape: BlockShape): Boolean = shape.isAirLike

    override fun sameBlock(a: BlockShape, b: BlockShape): Boolean =
        a.data == b.data || a.data.value.substringBefore('[') == b.data.value.substringBefore('[')

    override fun isMovingBlock(entity: EntityShape): Boolean = entity.type.value.endsWith(FALLING_BLOCK_SUFFIX)

    override fun isHanging(entity: EntityShape): Boolean = entity.type.value.substringAfter(':') in HangingEntity.ids

    override fun dropsWhenBlockReturns(entity: EntityShape): Boolean =
        entity.type.value.substringAfter(':') in HangingEntity.knockedOffIds
}
