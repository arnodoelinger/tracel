package com.tracel.platform.paper.bukkit.rollback.structure.block.check

import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.rollback.structure.fluid.snowShapeUncached
import com.tracel.platform.paper.cartridges.fluid.isFluidShape
import com.tracel.platform.paper.cartridges.fluid.makesBubbles
import com.tracel.platform.paper.cartridges.fluid.poursLikeFluid
import com.tracel.platform.paper.cartridges.hazard.isFireBlock
import org.bukkit.block.data.Levelled
import org.bukkit.block.data.Waterlogged
import java.util.Collections
import java.util.EnumSet
import java.util.concurrent.ConcurrentHashMap

/**
 * What a block state means to a restore, worked out once per distinct state string.
 *
 * Each of these used to go through [BlockDataCache] and the server's material lookup
 * every time it was asked, and a restore asks several of them about every one of a few
 * million steps while there are only thousands of states.
 */
internal object ShapeTraits {
    private val cache = ConcurrentHashMap<String, Set<Trait>>()

    /**
     * What a restore can ask about a block state.
     */
    enum class Trait {
        STANDS_ALONE,
        GRAVITY,
        SOLID,
        FIRE,
        AIR,
        SNOW,
        FLUID,
        FEEDS_BUBBLES,
        TOUCHES_FLUID,
        FLOWING,
    }

    /**
     * The traits of [shape], cached by its state string.
     */
    fun of(shape: BlockShape): Set<Trait> = cache.getOrPut(shape.data.value) { compute(shape) }

    private fun compute(shape: BlockShape): Set<Trait> {
        val material = BlockDataCache.of(shape.data)?.material
        val traits = EnumSet.noneOf(Trait::class.java)
        if (material == null || (material.isSolid && !material.hasGravity())) traits += Trait.STANDS_ALONE
        if (material?.hasGravity() == true) traits += Trait.GRAVITY
        if (material?.isSolid == true) traits += Trait.SOLID
        if (material?.isFireBlock() == true) traits += Trait.FIRE
        if (material?.isAir == true) traits += Trait.AIR
        if (snowShapeUncached(shape)) traits += Trait.SNOW
        val data = BlockDataCache.of(shape.data)
        val fluid = isFluidShape(shape)
        if (fluid) traits += Trait.FLUID
        if (material?.makesBubbles() == true) traits += Trait.FEEDS_BUBBLES
        if (fluid || data == null || data is Waterlogged) traits += Trait.TOUCHES_FLUID
        if (data is Levelled && data.material.poursLikeFluid() && data.level != 0) traits += Trait.FLOWING
        return Collections.unmodifiableSet(traits)
    }
}
