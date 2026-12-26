package com.tracel.platform.paper.listener.world.cell

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.blame.CrackCell
import com.tracel.platform.common.capture.blame.Fluid
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.isAirLike
import com.tracel.platform.common.capture.material.drop.released
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.common.util.geometry.structuralPartnerOf
import com.tracel.platform.game.BlockStates
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.changedBy
import com.tracel.platform.game.blame.loosened
import com.tracel.platform.game.block.fluid
import com.tracel.platform.game.block.onlyCharged
import com.tracel.platform.game.block.shapedByNeighbours
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.around
import com.tracel.platform.paper.capture.block.fallsOff
import com.tracel.platform.paper.capture.block.spot
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.block.toHolderId
import com.tracel.platform.paper.capture.block.toShape
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.ChangeEcho
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.handle
import io.papermc.paper.event.block.BlockBreakBlockEvent
import io.papermc.paper.event.block.VaultChangeStateEvent
import net.minecraft.world.item.DispensibleContainerItem
import net.minecraft.world.level.block.BubbleColumnBlock
import net.minecraft.world.level.block.LiquidBlock
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.block.data.Waterlogged
import org.bukkit.block.data.type.Chest
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.Player
import org.bukkit.event.block.*
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityEnterBlockEvent
import org.bukkit.event.entity.ProjectileHitEvent
import org.bukkit.event.player.PlayerBucketEmptyEvent
import org.bukkit.event.player.PlayerBucketFillEvent
import java.util.*

/**
 * World-shape edits listener.
 */
internal class BlockChangeListener(
    capture: EventCapture,
    private val redstoneTriggers: RedstoneTrigger,
) : TracelListener(capture) {
    private val trampled = tickMap<BlockPos, HolderId>(1)
    private val destroyed = tickSet<BlockPos>(2)

    @Observes
    fun onPlace(event: BlockPlaceEvent) {
        if (event is BlockMultiPlaceEvent) return
        val player = event.player.uniqueId
        shape.edit(
            block = event.block,
            reason = Reason.byPlayer(player, ActionKind.BLOCK_PLACE),
            after = event.block.toShape(),
            before = event.blockReplacedState.toShape(),
        )
        touched(player, event.block)
        rereadNeighbours(event.block, player)
    }

    @Observes
    fun onMultiPlace(event: BlockMultiPlaceEvent) = shape.edits(
        reason = Reason.byPlayer(event.player.uniqueId, ActionKind.BLOCK_PLACE),
        world = event.block.world,
        edits = event.replacedBlockStates.map { BlockEdit(it.toBlockPos(), it.toShape(), it.block.toShape()) },
    )

    @Observes
    fun onBreak(event: BlockBreakEvent) {
        val block = event.block
        val player = event.player.uniqueId
        val broken = Reason.byPlayer(player, ActionKind.BLOCK_BREAK)
        if (block.leavesWater()) shape.reread(broken, listOf(block)) else shape.removed(block, broken)
        touched(player, block)
        block.otherHalf()?.let { half ->
            // The other half of a chest stays, as a chest of its own
            shape.reread(if (half.blockData is Chest) Reason.byPlayer(player) else broken, listOf(half))
        }
        rereadNeighbours(block, player)
        // Redstone dust, rails and repeaters go without an event
        shape.reread(broken, block.around.filter { !it.type.isAir }) {
            it.after.isAirLike && !it.before.isAirLike && it.at !in destroyed && it.before.fallsOff(block.world, it.at)
        }
        shape.reread(Reason.byPlayer(player), gravityAbove(block))
    }

    @Observes(ignoreCancelled = false)
    fun onBreakBlock(event: BlockBreakBlockEvent) {
        val by = FluidCell.ownerOf(event.source.spot()) ?: FluidCell.ownerOf(event.block.spot())
        shape.removed(event.block, Reason.of(ActionKind.BLOCK_BREAK, by))
    }

    @Observes
    fun onDestroy(event: BlockDestroyEvent) {
        val block = event.block
        destroyed.add(block.toBlockPos())
        if (ChangeEcho.repeats(block, event.newState)) return
        // The wheat on a trampled field goes with whoever trampled it
        val by = block.spot().undoneBy?.let(HolderId::Player) ?: trampled[block.getRelative(BlockFace.DOWN).toBlockPos()]
        shape.edit(block, Reason.of(ActionKind.BLOCK_BREAK, by), after = BlockShape(BlockDataKey(event.newState.asString)))
    }

    @Observes
    fun onEntityChangeBlock(event: EntityChangeBlockEvent) {
        val block = event.block
        val entity = event.entity
        // A falling block changes two cells: the one it leaves, still its own block, then the one it lands in
        val leaves = entity is FallingBlock && block.type == entity.blockData.material
        val reason = if (leaves) block.spot().loosened() else changedBy(entity.handle)
        val by = reason.by
        if (leaves && by is HolderId.Player) TouchCell.dropped(entity.uniqueId, by.uuid)
        if (by != null) CrackCell.cracked(block.spot(), by)
        ChangeEcho.logged(block, event.blockData)
        shape.edit(block, reason, after = BlockShape(BlockDataKey(event.blockData.asString)))
        if (block.type == Material.FARMLAND && by != null) trampled.put(block.toBlockPos(), by)
    }

    @Observes
    fun onEntityEnterBlock(event: EntityEnterBlockEvent) =
        shape.reread(changedBy(event.entity.handle), listOf(event.block))

    @Observes
    fun onProjectileHit(event: ProjectileHitEvent) {
        val player = event.entity.shooter as? Player ?: return
        event.hitBlock?.let { TouchCell.remember(player.uniqueId, it.spot()) }
    }

    @Observes
    fun onDispenseBucket(event: BlockDispenseEvent) {
        if (event.item.handle.item !is DispensibleContainerItem) return
        val block = event.block
        val facing = (block.blockData as? Directional)?.facing ?: return
        val by = redstoneTriggers.recentPressNear(block.toBlockPos()) ?: block.toHolderId()
        shape.reread(Reason(ActionKind.BLOCK_CHANGE, CauseKind.DISPENSER, by), listOf(block.getRelative(facing)))
    }

    @Observes
    fun onSpongeAbsorb(event: SpongeAbsorbEvent) {
        val touched = (event.blocks.map { it.block } + event.block).distinct()
        val reason = Reason.of(ActionKind.BLOCK_CHANGE, TouchCell.sameTick(event.block.spot()))
        shape.reread(reason, touched)
        val plants = touched.filter { it.isWaterPlant() }
        if (plants.isNotEmpty()) material.releasing(
            deed = Deed(reason.cause, reason.by, event.block.toBlockPos()),
            releases = plants.map { it.toBlockPos().released },
        )
    }

    @Observes
    fun onBucketEmpty(event: PlayerBucketEmptyEvent) {
        val fluid = when (event.bucket) {
            Material.LAVA_BUCKET -> Fluid.LAVA
            Material.POWDER_SNOW_BUCKET -> null
            else -> Fluid.WATER
        }
        val player = event.player.uniqueId
        if (fluid == null) FluidCell.stirred(player, event.block.spot())
        else FluidCell.poured(player, event.block.spot(), fluid)
        shape.reread(Reason.byPlayer(player), listOf(event.block))
    }

    @Observes
    fun onBucketFill(event: PlayerBucketFillEvent) {
        FluidCell.taken(event.player.uniqueId, event.block.spot())
        shape.reread(Reason.byPlayer(event.player.uniqueId), listOf(event.block))
    }

    @Observes
    fun onSignChange(event: SignChangeEvent) =
        shape.reread(Reason.byPlayer(event.player.uniqueId, ActionKind.SIGN_EDIT), listOf(event.block))

    @Observes
    fun onVaultState(event: VaultChangeStateEvent) =
        shape.reread(Reason.of(ActionKind.BLOCK_CHANGE, event.player?.uniqueId), listOf(event.block))

    private fun rereadNeighbours(block: Block, by: UUID) =
        shape.reread(Reason.byPlayer(by), block.around.filter { it.handle.shapedByNeighbours }) {
            !it.after.isAirLike && !it.isOnlyCharged()
        }
}

private fun touched(player: UUID, block: Block) {
    TouchCell.remember(player, block.spot())
    val left = if (block.type == Material.ICE) Fluid.WATER else block.handle.fluid
    if (left != null) FluidCell.poured(player, block.spot(), left) else FluidCell.stirred(player, block.spot())
}

private fun Block.leavesWater(): Boolean =
    type == Material.ICE || (blockData as? Waterlogged)?.isWaterlogged == true

private fun BlockEdit.isOnlyCharged(): Boolean {
    val was = BlockStates.of(before.data.value) ?: return false
    return was.onlyCharged(BlockStates.of(after.data.value) ?: return false)
}

// Kelp and the like only live under water, and are water themselves
private fun Block.isWaterPlant(): Boolean =
    handle.fluid == Fluid.WATER && handle.block !is LiquidBlock && handle.block !is BubbleColumnBlock && blockData !is Waterlogged

private fun Block.otherHalf(): Block? =
    structuralPartnerOf(toBlockPos(), toShape())?.let { world.getBlockAt(it.x, it.y, it.z) }

private fun gravityAbove(broken: Block): List<Block> {
    val out = ArrayList<Block>()
    var at = broken.getRelative(BlockFace.UP)
    repeat(16) {
        if (!at.type.hasGravity()) return out
        out += at
        at = at.getRelative(BlockFace.UP)
    }
    return out
}
