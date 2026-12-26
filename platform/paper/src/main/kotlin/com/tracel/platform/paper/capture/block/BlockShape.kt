package com.tracel.platform.paper.capture.block

import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.server.classes.ServerClass
import com.tracel.platform.common.util.geometry.structuralPartnerOf
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.block.BlockShapes
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.handle
import net.minecraft.world.level.block.entity.BlockEntity
import org.bukkit.Bukkit
import org.bukkit.World
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.block.TileState
import net.minecraft.core.BlockPos as GamePos

private val SIDES = BlockFace.entries.filter { it.isCartesian }
private val tile = ServerClass.CRAFT_TILE.load().getMethod("getBlockEntity")

internal val Block.around: List<Block> get() = SIDES.map(::getRelative)

/**
 * World-log coordinate of this block.
 */
fun Block.toBlockPos(): BlockPos = BlockPos(WorldId(world.uid), x, y, z)

/**
 * World-log coordinate of this block state.
 */
fun BlockState.toBlockPos(): BlockPos = BlockPos(WorldId(world.uid), x, y, z)

/**
 * How this looks to history: its state and what is written on it, without what is inside.
 */
fun Block.toShape(): BlockShape = BlockShapes.at(world.handle, at)

/**
 * Same as [Block.toShape], from an already-loaded state.
 */
fun BlockState.toShape(): BlockShape = BlockShapes.of(blockData.handle, (this as? TileState)?.let { tile.invoke(it) as BlockEntity })

/**
 * @return whether this block has a block entity.
 */
fun Block.mayHaveTile(): Boolean = handle.hasBlockEntity()

/**
 * Whether nothing [at] this place would hold this block now.
 */
internal fun BlockShape.fallsOff(world: World, at: BlockPos): Boolean =
    BlockStates.of(data.value)?.canSurvive(world.handle, GamePos(at.x, at.y, at.z)) == false

/**
 * Whether this block, once [at] this place, went together with what held it or with its other half.
 */
internal fun BlockShape.leavesWithOthers(at: BlockPos): Boolean =
    structuralPartnerOf(at, this) != null || Bukkit.getWorld(at.world.uuid)?.let { fallsOff(it, at) } == true
