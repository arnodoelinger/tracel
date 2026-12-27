package com.tracel.platform.game.block

import com.tracel.platform.common.capture.blame.Fluid
import com.tracel.platform.game.isBrittle
import com.tracel.platform.game.isIcicle
import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.core.registries.Registries
import net.minecraft.resources.Identifier
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.tags.TagKey
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.*
import net.minecraft.world.level.block.piston.MovingPistonBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
import net.minecraft.world.level.material.LavaFluid
import net.minecraft.world.level.material.WaterFluid

private const val MELT_LIGHT = 4

// Not in every version
private val MELTS = TagKey.create(Registries.BLOCK, Identifier.withDefaultNamespace("melts_icicle_above"))

// What comes and goes by itself, and what redstone does
private val MOMENTARY = setOf(
    BlockStateProperties.POWERED, BlockStateProperties.POWER, BlockStateProperties.OPEN, BlockStateProperties.TILT,
    BlockStateProperties.SCULK_SENSOR_PHASE, BlockStateProperties.LIT, BlockStateProperties.TRIGGERED,
    BlockStateProperties.DISARMED,
)
private val HATCHING = setOf(BlockStateProperties.HATCH, BlockStateProperties.DRIED_GHAST_HYDRATION_LEVELS)

/**
 * Fire, fluids and air come and go by the thousand.
 */
public val BlockState.restless: Boolean
    get() = isAir || block is LiquidBlock || block is BaseFireBlock || block is BubbleColumnBlock

/**
 * Whether how this block looks depends on what stands next to it: a fence connects,
 * a chest pairs, stairs turn.
 */
public val BlockState.shapedByNeighbours: Boolean
    get() = block is ChestBlock || block is FenceBlock || block is WallBlock || block is IronBarsBlock ||
            block is StairBlock || block === Blocks.REDSTONE_WIRE || block is TripWireBlock

/**
 * Whether clicking this block can blow it up: a bed or an anchor out of its world.
 */
public val BlockState.blastsWhenUsed: Boolean get() = isBed || block is RespawnAnchorBlock

public val BlockState.isBed: Boolean get() = `is`(BlockTags.BEDS)

/**
 * What the game calls this block. Only those of other mods keep their namespace.
 */
public val Block.id: String get() = BuiltInRegistries.BLOCK.getKey(this).toString().removePrefix("minecraft:")

/**
 * Whether this block cracks under whoever stands on it.
 */
public val BlockState.cracksUnderfoot: Boolean get() = block.isBrittle

/**
 * Whether this block is on its way with a piston.
 */
public val BlockState.isPushed: Boolean get() = block is MovingPistonBlock

/**
 * Whether this block gives a signal, or shows that it gets one.
 */
public val BlockState.isWired: Boolean get() = isSignalSource || hasProperty(BlockStateProperties.POWERED)

/**
 * Whether [after] is this very block a stage further: wheat, a hatching egg,
 * a vine on one more side.
 */
public fun BlockState.grewInto(after: BlockState): Boolean {
    if (block !== after.block) return false
    val changed = properties.filter { getValue(it) != after.getValue(it) }
    return when (block) {
        // Their age only counts down to the next piece
        is CactusBlock, is SugarCaneBlock, is GrowingPlantHeadBlock, is BaseFireBlock, is IceBlock -> false
        is VineBlock -> true
        else -> changed.any { it.name == BlockStateProperties.AGE_7.name || it in HATCHING }
    }
}

/**
 * Whether only that differs in [after] what passes by itself: something
 * is pressed, lit or open.
 */
public fun BlockState.onlyStirred(after: BlockState): Boolean =
    block === after.block && properties.all { it in MOMENTARY || getValue(it) == after.getValue(it) }

/**
 * Whether it is the same dust that only carries another signal.
 */
public fun BlockState.onlyCharged(after: BlockState): Boolean =
    block === Blocks.REDSTONE_WIRE && block === after.block &&
            setValue(BlockStateProperties.POWER, after.getValue(BlockStateProperties.POWER)) == after

/**
 * Whether the icicle [at] here is too warm to stay. Nobody did it then.
 */
public fun BlockState.melts(level: ServerLevel, at: BlockPos): Boolean {
    if (!block.isIcicle) return false
    return level.dimension() == Level.NETHER || level.getBrightness(LightLayer.BLOCK, at) > MELT_LIGHT ||
            level.getBlockState(at.below()).`is`(MELTS) ||
            level.getBlockState(at.below(2)).`is`(MELTS)
}

/**
 * What flows here: it may be the fluid itself, be waterlogged, or live under water like kelp.
 */
public val BlockState.fluid: Fluid?
    get() = when (fluidState.type) {
        is WaterFluid -> Fluid.WATER
        is LavaFluid -> Fluid.LAVA
        else -> null
    }
