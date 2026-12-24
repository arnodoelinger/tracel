package com.tracel.engine.rollback.world

import com.tracel.engine.model.item.ItemKey
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.engine.model.world.entity.EntityShape
import com.tracel.engine.model.world.entity.EntityTypeKey

/**
 * What the game knows about its blocks, items and entities, and a rollback has to be told.
 */
public interface Rules {
    /**
     * Nothing at all stands in a cell shaped like [shape].
     */
    public fun isEmpty(shape: BlockShape): Boolean

    /**
     * [a] and [b] are the same block, as far as telling one's work from
     * another's goes: a changed state (facing, power, water level) does not
     * make a different block.
     */
    public fun sameBlock(a: BlockShape, b: BlockShape): Boolean = a.data == b.data

    /**
     * A change that found [before] goes on from the one that left [after].
     *
     * Another block there means somebody put it in unseen, and it is not ours to take away.
     */
    public fun follows(after: BlockShape, before: BlockShape): Boolean =
        before == after || isEmpty(before) || sameBlock(before, after)

    /**
     * [a] and [b] are one state of one block, apart from what the game works
     * out from the neighbors.
     */
    public fun sameState(a: BlockShape, b: BlockShape): Boolean = a == b

    /**
     * A block put on top turns [before] into [after].
     */
    public fun smothers(before: BlockShape, after: BlockShape): Boolean = false

    /**
     * [entity] is a block in motion: it exists only until it lands, and is never worth putting back.
     */
    public fun isMovingBlock(entity: EntityShape): Boolean

    /**
     * [entity] hangs off a block, and cannot share its cell with one.
     */
    public fun isHanging(entity: EntityShape): Boolean

    /**
     * [entity] comes loose when a block is put back where it hung.
     */
    public fun dropsWhenBlockReturns(entity: EntityShape): Boolean

    /**
     * An entity of this [type] changes blocks wherever it walks, and what it left goes when it does.
     */
    public fun leavesTrail(type: EntityTypeKey): Boolean = false

    /**
     * [shape] needs nothing around it to stay where it is.
     */
    public fun standsAlone(shape: BlockShape): Boolean

    /**
     * [shape] keeps items in it.
     */
    public fun holdsItems(shape: BlockShape): Boolean

    /**
     * [shape] has a redstone state, and must hear that it changed.
     */
    public fun isRedstone(shape: BlockShape): Boolean

    /**
     * The cell, if any, that [shape] pairs with: the other half of something one block
     * cannot hold.
     */
    public fun partnerOf(at: BlockPos, shape: BlockShape): BlockPos?

    /**
     * [item] loses something by being used, so that taking it back needs its wear.
     */
    public fun wears(item: ItemKey): Boolean
}
