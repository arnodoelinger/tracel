package com.tracel.platform.paper.bukkit.rollback

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.EntityTypeKey
import com.tracel.engine.rollback.world.Rules
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.command.VANILLA_NAMESPACE
import com.tracel.platform.paper.bukkit.rollback.material.item.WornStacks
import com.tracel.platform.paper.bukkit.rollback.structure.block.check.ShapeTraits
import com.tracel.platform.paper.bukkit.world.structuralPartnerOf
import com.tracel.platform.paper.cartridges.cargo.containerBlockNamed
import com.tracel.platform.paper.cartridges.common.isAirLike
import com.tracel.platform.paper.cartridges.common.sameButDerived
import com.tracel.platform.paper.cartridges.entity.FALLING_BLOCK_SUFFIX
import com.tracel.platform.paper.cartridges.entity.HangingEntity
import org.bukkit.block.data.AnaloguePowerable
import org.bukkit.block.data.Lightable
import org.bukkit.block.data.Powerable

private val SMOTHERABLE = setOf("grass_block", "mycelium", "dirt_path", "farmland")

// It lays snow under itself as it goes
private const val SNOW_GOLEM = "snow_golem"

private const val SMOTHERED = "minecraft:dirt"

/**
 * What a rollback has to know about the vanilla world.
 */
internal object VanillaWorldRules : Rules {
    override fun isEmpty(shape: BlockShape): Boolean = shape.isAirLike

    override fun sameBlock(a: BlockShape, b: BlockShape): Boolean =
        a.data == b.data || a.data.value.substringBefore('[') == b.data.value.substringBefore('[')

    override fun sameState(a: BlockShape, b: BlockShape): Boolean =
        a == b || a.extras == b.extras && sameButDerived(a.data.value, b.data.value)

    override fun smothers(before: BlockShape, after: BlockShape): Boolean =
        after.data.value == SMOTHERED && before.data.value.substringBefore('[').removePrefix(VANILLA_NAMESPACE) in SMOTHERABLE

    override fun isMovingBlock(entity: EntityShape): Boolean = entity.type.value.endsWith(FALLING_BLOCK_SUFFIX)

    override fun isHanging(entity: EntityShape): Boolean = entity.type.value.substringAfter(':') in HangingEntity.ids

    override fun dropsWhenBlockReturns(entity: EntityShape): Boolean =
        entity.type.value.substringAfter(':') in HangingEntity.knockedOffIds

    override fun leavesTrail(type: EntityTypeKey): Boolean = type.value.removePrefix(VANILLA_NAMESPACE) == SNOW_GOLEM

    override fun standsAlone(shape: BlockShape): Boolean = ShapeTraits.Trait.STANDS_ALONE in ShapeTraits.of(shape)

    override fun holdsItems(shape: BlockShape): Boolean = containerBlockNamed(shape.data.value)

    override fun isRedstone(shape: BlockShape): Boolean = when (BlockDataCache.of(shape.data)) {
        is Powerable, is AnaloguePowerable, is Lightable -> true
        else -> false
    }

    override fun partnerOf(at: BlockPos, shape: BlockShape): BlockPos? = structuralPartnerOf(at, shape)

    override fun wears(item: ItemKey): Boolean = WornStacks.wears(item)
}
