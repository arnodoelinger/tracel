package com.tracel.platform.game.live

import com.tracel.engine.model.world.block.BlockExtras
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.guard.SelfManagedWorldGuard
import com.tracel.platform.common.rollback.items.Slots
import com.tracel.platform.common.rollback.world.Box
import com.tracel.platform.common.rollback.world.LiveBlock
import com.tracel.platform.common.util.runtime.Warnings
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.block.BlockShapes
import com.tracel.platform.game.block.id
import com.tracel.platform.game.burnsForeverIn
import com.tracel.platform.game.charges
import com.tracel.platform.game.item.BREWING_FUEL
import com.tracel.platform.game.item.cargo
import com.tracel.platform.game.item.stackOf
import com.tracel.platform.game.item.wholeCargoAt
import net.minecraft.commands.arguments.blocks.BlockStateParser
import net.minecraft.core.BlockPos
import net.minecraft.core.component.DataComponents
import net.minecraft.server.level.ServerLevel
import net.minecraft.world.item.ItemStack
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.SoulFireBlock
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity
import net.minecraft.world.level.block.entity.BlockEntity
import net.minecraft.world.level.block.entity.BrewingStandBlockEntity
import net.minecraft.world.level.block.entity.CampfireBlockEntity
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.level.pathfinder.PathType
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator
import net.minecraft.world.phys.AABB
import java.util.logging.Logger

private val LOG = Logger.getLogger("com.tracel.GameLiveBlock")

private const val QUIET = Block.UPDATE_CLIENTS or Block.UPDATE_KNOWN_SHAPE or Block.UPDATE_SUPPRESS_DROPS or
        Block.UPDATE_SKIP_ON_PLACE or Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS
private const val BREWING_CHARGES = 20
private val HURTS = setOf(PathType.LAVA, PathType.FIRE, PathType.DAMAGING, PathType.DAMAGE_CAUTIOUS, PathType.POWDER_SNOW)

/**
 * A block of the game for a restore.
 */
internal class GameLiveBlock(
    private val level: ServerLevel,
    private val at: BlockPos,
    private val guard: SelfManagedWorldGuard,
) : LiveBlock {
    override val data: String get() = BlockStateParser.serialize(state)
    override val shape: BlockShape get() = BlockShapes.at(level, at)
    override val hasTile: Boolean get() = state.hasBlockEntity()
    override val onlyTicks: Boolean get() = tile.let { it is AbstractFurnaceBlockEntity || it is BrewingStandBlockEntity || it is CampfireBlockEntity }
    override val hurts: Boolean get() = Ways.at(level, at) in HURTS
    override val letsThrough: Boolean get() = state.getCollisionShape(level, at).isEmpty
    override val boxes: List<Box> get() = state.getCollisionShape(level, at).toAabbs().map { it.box }
    override val slots: Slots? get() = tile?.let { tile -> tile.cargo()?.let { TileSlots(tile, it, guard) } }
    override val wholeSlots: Slots? get() = tile?.let { tile -> level.wholeCargoAt(at)?.let { TileSlots(tile, it, guard) } }

    override val keepsFire: Boolean
        get() {
            val under = level.getBlockState(at.below())
            return under.burnsForeverIn(level.dimensionType()) || SoulFireBlock.canSurviveOnBlock(under)
        }

    private val state: BlockState get() = level.getBlockState(at)
    private val tile: BlockEntity? get() = if (state.hasBlockEntity()) level.getBlockEntity(at) else null

    private object Ways : WalkNodeEvaluator() {
        fun at(level: ServerLevel, at: BlockPos): PathType = getPathTypeFromState(level, at)
    }

    override fun bears(data: String): Boolean = BlockStates.of(data)?.canSurvive(level, at) ?: true

    override fun put(data: String, physics: Boolean) {
        val state = BlockStates.of(data)
        if (state == null) {
            Warnings.once(LOG, "state:$data") { "Unknown block state $data. Left alone." }
            return
        }
        guard.whileRestoring { val _ = level.setBlock(at, state, if (physics) Block.UPDATE_ALL else QUIET) }
    }

    override fun put(shape: BlockShape) {
        put(shape.data.value)
        val tile = tile ?: return
        val written = shape.extras as? BlockExtras.Opaque
        // What stands may have a text the recorded one did not
        if (written == null && this.shape.extras == null) return
        val stack = { written?.let { stackOf(it.bytes) } ?: ItemStack(state.block) }
        runCatching { guard.whileRestoring { tile.write(stack()) } }.onFailure {
            Warnings.once(LOG, "extras:${state.block.id}") {
                "${state.block.id} restored without its block entity detail (${it.message})."
            }
        }
    }

    override fun showSlots() {
        val tile = tile ?: return
        tile.setChanged()
        // It would eat one of what the ledger just gave back
        if (tile is BrewingStandBlockEntity) {
            if (tile.charges == 0 && tile.canPlaceItem(BREWING_FUEL, tile.getItem(BREWING_FUEL))) tile.charges = BREWING_CHARGES
        }
        level.sendBlockUpdated(at, state, state, Block.UPDATE_CLIENTS)
    }

    override fun tick() = state.tick(level, at, level.random)

    override fun tickFluid() = state.fluidState.tick(level, at, state)

    // Loading takes out what is inside: the ledger has its own word on that
    private fun BlockEntity.write(stack: ItemStack) {
        val world = this@GameLiveBlock.level
        val cargo = cargo()
        val inside = cargo?.let { List(it.size) { slot -> it[slot].copy() } }
        val _ = stack.get(DataComponents.BLOCK_ENTITY_DATA)?.loadInto(this, world.registryAccess())
        applyComponentsFromItemStack(stack)
        inside?.forEachIndexed { slot, there ->
            // Putting nothing into a crafter's closed slot would open it
            if (!there.isEmpty || !cargo[slot].isEmpty) cargo[slot] = there
        }
        setChanged()
        world.sendBlockUpdated(at, blockState, blockState, Block.UPDATE_CLIENTS)
    }
}

internal val AABB.box: Box get() = Box(minX, minY, minZ, maxX, maxY, maxZ)
