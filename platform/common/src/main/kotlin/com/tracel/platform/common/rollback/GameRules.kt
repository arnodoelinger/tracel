package com.tracel.platform.common.rollback

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.engine.rollback.world.Rules
import com.tracel.platform.common.capture.isAirLike
import com.tracel.platform.common.rollback.block.BlockTrait
import com.tracel.platform.common.rollback.block.blockName
import com.tracel.platform.common.rollback.block.sameButDerived
import com.tracel.platform.common.rollback.block.standsAlone
import com.tracel.platform.common.rollback.block.traits
import com.tracel.platform.common.rollback.structure.isRedstone
import com.tracel.platform.common.rollback.world.FALLING_BLOCK
import com.tracel.platform.common.rollback.world.PAINTING
import com.tracel.platform.common.rollback.world.SNOW_GOLEM
import com.tracel.platform.common.server.game
import com.tracel.platform.common.util.geometry.structuralPartnerOf

private const val SMOTHERED = "minecraft:dirt"

/**
 * What a plan asks about blocks, entities and items.
 */
public object GameRules : Rules {
    override fun isEmpty(shape: BlockShape): Boolean = shape.isAirLike
    override fun sameBlock(a: BlockShape, b: BlockShape): Boolean =
        a.data == b.data || a.data.value.blockName == b.data.value.blockName

    override fun sameState(a: BlockShape, b: BlockShape): Boolean =
        a == b || a.extras == b.extras && sameButDerived(a.data.value, b.data.value)

    override fun smothers(before: BlockShape, after: BlockShape): Boolean =
        after.data.value == SMOTHERED && BlockTrait.SOIL in before.traits && !before.data.value.endsWith("dirt")

    override fun isMovingBlock(entity: EntityShape): Boolean = entity.type.value == FALLING_BLOCK
    override fun isHanging(entity: EntityShape): Boolean = game.hangs(entity.type)
    override fun dropsWhenBlockReturns(entity: EntityShape): Boolean = entity.type.value == PAINTING
    override fun leavesTrail(type: EntityTypeKey): Boolean = type.value == SNOW_GOLEM
    override fun standsAlone(shape: BlockShape): Boolean = shape.standsAlone
    override fun holdsItems(shape: BlockShape): Boolean = BlockTrait.HOLDS_ITEMS in shape.traits
    override fun isRedstone(shape: BlockShape): Boolean = shape.data.value.isRedstone
    override fun partnerOf(at: BlockPos, shape: BlockShape): BlockPos? = structuralPartnerOf(at, shape)
    override fun wears(item: ItemKey): Boolean = game.wears(item)
}
