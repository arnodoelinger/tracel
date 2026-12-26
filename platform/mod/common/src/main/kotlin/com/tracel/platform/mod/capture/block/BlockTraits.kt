package com.tracel.platform.mod.capture.block

import net.minecraft.core.BlockPos
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.server.level.ServerLevel
import net.minecraft.tags.BlockTags
import net.minecraft.world.level.Level
import net.minecraft.world.level.LightLayer
import net.minecraft.world.level.block.*
import net.minecraft.world.level.block.piston.MovingPistonBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.block.state.properties.BlockStateProperties
//? if >=26.4 {
import net.minecraft.world.level.block.AbstractBedBlock as BedBlock
//?}
//? if >=26.3 {
//?} else {
/*import net.minecraft.world.level.block.RedStoneWireBlock as RedstoneWireBlock
*///?}

private const val MELT_LIGHT = 4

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
internal val BlockState.restless: Boolean
    get() = isAir || block is LiquidBlock || block is BaseFireBlock || block is BubbleColumnBlock

/**
 * Whether how this block looks depends on what stands next to it: a fence connects,
 * a chest pairs, stairs turn.
 */
internal val BlockState.shapedByNeighbours: Boolean
    get() = block is ChestBlock || block is FenceBlock || block is WallBlock || block is IronBarsBlock ||
            block is StairBlock || block is RedstoneWireBlock || block is TripWireBlock

/**
 * Whether clicking this block can blow it up: a bed or an anchor out of its world.
 */
internal val BlockState.blastsWhenUsed: Boolean get() = isBed || block is RespawnAnchorBlock

internal val BlockState.isBed: Boolean get() = block is BedBlock

/**
 * What the game calls this block. Only those of other mods keep their namespace.
 */
internal val Block.id: String get() = BuiltInRegistries.BLOCK.getKey(this).toString().removePrefix("minecraft:")

/**
 * Whether this block cracks under whoever stands on it.
 */
internal val BlockState.cracksUnderfoot: Boolean
    get() {
        //? if >=26.4 {
        return block is BrittleIceBlock
        //?} else {
        /*return false
        *///?}
    }

/**
 * Whether this block is on its way with a piston.
 */
internal val BlockState.isPushed: Boolean get() = block is MovingPistonBlock

/**
 * Whether [after] is this very block a stage further: wheat, a hatching egg,
 * a vine on one more side.
 */
internal fun BlockState.grewInto(after: BlockState): Boolean {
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
internal fun BlockState.onlyStirred(after: BlockState): Boolean =
    block === after.block && properties.all { it in MOMENTARY || getValue(it) == after.getValue(it) }

/**
 * Whether it is the same dust that only carries another signal.
 */
internal fun BlockState.onlyCharged(after: BlockState): Boolean =
    block is RedstoneWireBlock && block === after.block &&
            setValue(RedstoneWireBlock.POWER, after.getValue(RedstoneWireBlock.POWER)) == after

/**
 * Whether the icicle [at] here is too warm to stay. Nobody did it then.
 */
@Suppress("RedundantIf")
internal fun BlockState.melts(level: ServerLevel, at: BlockPos): Boolean {
    //? if >=26.4 {
    if (block !is IcicleBlock) return false
    return level.dimension() == Level.NETHER || level.getBrightness(LightLayer.BLOCK, at) > MELT_LIGHT ||
            level.getBlockState(at.below()).`is`(BlockTags.MELTS_ICICLE_ABOVE) ||
            level.getBlockState(at.below(2)).`is`(BlockTags.MELTS_ICICLE_ABOVE)
    //?} else {
    /*return false
    *///?}
}
