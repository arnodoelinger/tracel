package com.tracel.platform.fabric.live

import net.minecraft.world.level.block.HugeMushroomBlock
import net.minecraft.world.level.block.CreakingHeartBlock
import net.minecraft.world.level.block.CocoaBlock
import net.minecraft.world.level.block.VineBlock
import net.minecraft.world.level.block.HangingMossBlock
import net.minecraft.world.level.block.MangroveRootsBlock
import com.tracel.platform.fabric.capture.items.cargo
import net.minecraft.world.level.block.NetherrackBlock
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.block.state.BlockState
import com.tracel.platform.common.rollback.block.BlockTrait
import net.minecraft.world.level.block.LeavesBlock
import com.tracel.api.fabric.block
import net.minecraft.world.level.block.Fallable
import net.minecraft.world.level.block.EntityBlock
import net.minecraft.world.level.EmptyBlockGetter
import net.minecraft.world.level.block.BubbleColumnBlock
import com.tracel.platform.fabric.capture.block.isPushed
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.item.Items
import net.minecraft.world.level.block.SculkBehaviour
import net.minecraft.core.Direction
import net.minecraft.core.BlockPos
import net.minecraft.world.level.material.PushReaction
import net.minecraft.world.level.block.AmethystClusterBlock
//? if >=26.3 {
import net.minecraft.world.level.block.PathBlock
//?} else {
/*import net.minecraft.world.level.block.DirtPathBlock as PathBlock
*///?}

private const val SLIPPERY = 0.9f

//? if >=26.3 {
private val POPS = PushReaction.POPPED
//?} else {
/*private val POPS = PushReaction.DESTROY
*///?}

/**
 * What this state is to a restore.
 */
@Suppress("DEPRECATION")
internal val BlockState.traits: Set<BlockTrait>
    get() {
        val water = block === Blocks.WATER
        val lava = block === Blocks.LAVA
        val has = mapOf(
            BlockTrait.AIR to isAir,
            BlockTrait.SOLID to (isSolid && !getCollisionShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).isEmpty),
            BlockTrait.FALLS to (block is Fallable),
            BlockTrait.REPLACEABLE to canBeReplaced(),
            BlockTrait.WATER to water,
            BlockTrait.LAVA to lava,
            BlockTrait.BUBBLES to (block is BubbleColumnBlock),
            BlockTrait.WATERED to hasProperty(BlockStateProperties.WATERLOGGED),
            BlockTrait.WATERLOGGED to (getValueOrElse(BlockStateProperties.WATERLOGGED, false) == true),
            BlockTrait.FLOWING to ((water || lava) && !fluidState.isSource),
            BlockTrait.PUSHES_BUBBLES to `is`(BlockTags.ENABLES_BUBBLE_COLUMN_PUSH_UP),
            BlockTrait.PULLS_BUBBLES to `is`(BlockTags.ENABLES_BUBBLE_COLUMN_DRAG_DOWN),
            BlockTrait.FIRE to `is`(BlockTags.FIRE),
            BlockTrait.SNOW to `is`(BlockTags.SNOW),
            BlockTrait.LOG to `is`(BlockTags.LOGS),
            BlockTrait.LEAVES to (block is LeavesBlock),
            BlockTrait.TREE to (`is`(BlockTags.COMPLETES_FIND_TREE_TUTORIAL) || block is HugeMushroomBlock || growsOnTrees),
            BlockTrait.MUSHROOM to (block is HugeMushroomBlock),
            BlockTrait.EARTH to `is`(BlockTags.SUBSTRATE_OVERWORLD),
            BlockTrait.YIELDS to `is`(BlockTags.REPLACEABLE_BY_TREES),
            BlockTrait.GROWS to grows,
            BlockTrait.SOIL to (`is`(BlockTags.SUPPORTS_VEGETATION) || `is`(BlockTags.NYLIUM) ||
                    block is PathBlock || block is NetherrackBlock),
            BlockTrait.HOLDS_ITEMS to ((block as? EntityBlock)?.newBlockEntity(BlockPos.ZERO, this)?.cargo() != null),
            BlockTrait.PUSHED to isPushed,
        )
        return has.filterValues { it }.keys
    }

private val BlockState.growsOnTrees: Boolean
    get() = block is VineBlock || block is CocoaBlock || block === Blocks.BEE_NEST || block is MangroveRootsBlock ||
            block is HangingMossBlock || block is CreakingHeartBlock || block === Blocks.SHROOMLIGHT

private val BlockState.grows: Boolean
    get() {
        val breaks = pistonPushReaction == POPS
        return when {
            breaks && (isRandomlyTicking || block.asItem() === Items.AIR) -> true
            // Buds, spikes and melons have an item and never tick, and ice does not break when pushed
            block is AmethystClusterBlock || block is SculkBehaviour -> true
            properties.any { it.name == "age" || it.name == "vertical_direction" } -> true
            isRandomlyTicking && block.friction > SLIPPERY -> true
            else -> breaks && isRedstoneConductor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) &&
                    properties.none { it.valueClass == Direction::class.java }
        }
    }
