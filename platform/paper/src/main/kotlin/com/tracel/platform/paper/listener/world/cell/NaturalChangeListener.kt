package com.tracel.platform.paper.listener.world.cell

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.DragonEggCell
import com.tracel.platform.common.capture.blame.around
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.game.blame.Reason
import com.tracel.platform.game.blame.changedBy
import com.tracel.platform.game.blame.cracked
import com.tracel.platform.game.blame.dried
import com.tracel.platform.game.blame.flowed
import com.tracel.platform.game.blame.hardened
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.capture.block.spot
import com.tracel.platform.paper.capture.block.toBlockPos
import com.tracel.platform.paper.capture.block.toShape
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.ChangeEcho
import com.tracel.platform.paper.listener.support.freezesWaterBeside
import com.tracel.platform.paper.listener.support.waterBeside
import com.tracel.platform.paper.server.at
import com.tracel.platform.paper.server.handle
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.BlockState
import org.bukkit.block.data.Directional
import org.bukkit.block.data.Snowable
import org.bukkit.entity.LightningStrike
import org.bukkit.entity.Player
import org.bukkit.event.block.*
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.weather.LightningStrikeEvent
import org.bukkit.event.world.PortalCreateEvent
import org.bukkit.event.world.StructureGrowEvent
import java.util.*

/**
 * World-caused shape edits.
 */
internal class NaturalChangeListener(capture: EventCapture) : TracelListener(capture) {
    private val fertilized = tickSet<BlockPos>(1)
    private val seenBolts = tickSet<UUID>(BOLT_SEEN_TICKS)

    @Observes
    fun onBoneMeal(event: PlayerInteractEvent) {
        val block = event.clickedBlock ?: return
        if (event.action == Action.RIGHT_CLICK_BLOCK && event.item?.type == Material.BONE_MEAL) fertilized.add(block.toBlockPos())
    }

    @Observes
    fun onBoneMealShot(event: BlockDispenseEvent) {
        val facing = (event.block.blockData as? Directional)?.facing ?: return
        if (event.item.type == Material.BONE_MEAL) fertilized.add(event.block.getRelative(facing).toBlockPos())
    }

    @Observes
    fun onForm(event: BlockFormEvent) {
        if (event is BlockSpreadEvent || event is EntityBlockFormEvent) return
        if (event.newState.type.comesOfCold()) shape.became(event.block, event.newState)
        else shape.became(event.block, event.newState, event.block.spot().hardened())
    }

    @Observes
    fun onEntityForm(event: EntityBlockFormEvent) {
        val reason = changedBy(event.entity.handle)
        shape.became(event.block, event.newState, reason)
        val below = event.block.getRelative(BlockFace.DOWN)
        if (below.blockData is Snowable) shape.reread(reason, listOf(below))
    }

    @Observes
    fun onFade(event: BlockFadeEvent) {
        val block = event.block
        if (ChangeEcho.repeats(block, event.newState.blockData)) return
        if (event.newState.type.isAir) ChangeEcho.logged(block, event.newState.blockData)
        val spot = block.spot()
        when {
            spot.cracks -> shape.became(block, event.newState, spot.cracked())
            block.type.isCoral() -> shape.became(block, event.newState, spot.dried())
            else -> shape.became(block, event.newState)
        }
    }

    @Observes
    fun onLeavesDecay(event: LeavesDecayEvent) = shape.removed(event.block)

    @Observes
    fun onSpread(event: BlockSpreadEvent) {
        if (Tag.FIRE.isTagged(event.newState.type) || event.block.isFertilized()) return
        shape.became(event.block, event.newState, GROWN)
    }

    @Observes
    fun onGrow(event: BlockGrowEvent) {
        if (event is BlockFormEvent || event.block.isFertilized()) return
        shape.became(event.block, event.newState, GROWN)
    }

    @Observes
    fun onStructureGrow(event: StructureGrowEvent) {
        if (event.player == null && !event.isFromBonemeal) shape.edits(GROWN, event.world, event.blocks.map(::grown))
    }

    @Observes
    fun onFertilize(event: BlockFertilizeEvent) {
        val by = event.player?.uniqueId
        val shotBy = if (by == null) DispenseCell.at(event.block.toBlockPos()) else null
        shape.edits(
            reason = if (shotBy != null) Reason(ActionKind.BLOCK_GROW, CauseKind.DISPENSER, shotBy)
            else Reason.of(ActionKind.BLOCK_GROW, by, CauseKind.GROWTH),
            world = event.block.world,
            edits = event.blocks.map(::grown),
        )
    }

    private fun grown(state: BlockState) = BlockEdit(state.toBlockPos(), state.block.toShape(), state.toShape())

    // The game first says it grew, then that somebody made it grow
    private fun Block.isFertilized(): Boolean = toBlockPos().let { at -> at in fertilized || at.around.any { it in fertilized } }

    @Observes
    fun onPortalCreate(event: PortalCreateEvent) {
        val by = (event.entity as? Player)?.uniqueId
        shape.reread(Reason.of(ActionKind.BLOCK_PLACE, by), event.blocks.map { it.block })
    }

    @Observes
    fun onFromTo(event: BlockFromToEvent) {
        val from = event.block
        val to = event.toBlock
        if (from.type == Material.DRAGON_EGG) shape.reread(
            Reason.of(ActionKind.BLOCK_CHANGE, DragonEggCell.lastAt(from.toBlockPos()), CauseKind.FLUID),
            listOf(from, to),
        ) else shape.flowed(to, to.spot().flowed(from.spot()))
    }

    @Observes
    fun onFluidLevel(event: FluidLevelChangeEvent) {
        val spot = event.block.spot()
        shape.flowed(event.block, spot.flowed(spot))
    }

    @Observes
    fun onMoisture(event: MoistureChangeEvent) = shape.became(event.block, event.newState)

    // No event reports these: the world writes them straight in. Read them after instead
    @Observes
    @Suppress("DEPRECATION")
    fun onPlaceUnderWater(event: BlockPlaceEvent) {
        val block = event.blockPlaced
        val by = Reason.byPlayer(event.player.uniqueId)
        if (block.type == Material.WET_SPONGE && block.world.isUltraWarm) shape.reread(by, listOf(block))
        if (block.type.makesBubbles() || event.blockReplacedState.type.makesBubbles()) bubbleColumn(block, by)
        if (block.type.freezesWaterBeside()) shape.reread(by, block.waterBeside())
    }

    @Observes
    fun onBreakUnderWater(event: BlockBreakEvent) {
        if (event.block.type.makesBubbles()) bubbleColumn(event.block, Reason.byPlayer(event.player.uniqueId))
    }

    private fun bubbleColumn(base: Block, reason: Reason) {
        val column = ArrayList<Block>()
        var cell = base.getRelative(BlockFace.UP)
        while (cell.y < base.world.maxHeight && (cell.type == Material.WATER || cell.type == Material.BUBBLE_COLUMN)) {
            column += cell
            cell = cell.getRelative(BlockFace.UP)
        }
        shape.reread(reason, column, delayTicks = BUBBLE_DELAY_TICKS)
    }

    @Observes
    fun onLightning(event: LightningStrikeEvent) = struck(event.lightning)

    @Observes
    fun onLightningSpawn(event: EntityAddToWorldEvent) {
        (event.entity as? LightningStrike)?.let(::struck)
    }

    private fun struck(bolt: LightningStrike) {
        if (!seenBolts.add(bolt.uniqueId)) return
        val hit = bolt.location.block
        val near = ArrayList<Block>(LIGHTNING_REACH)
        for (dx in -1..1) for (dy in -2..0) for (dz in -1..1) near += hit.getRelative(dx, dy, dz)
        shape.reread(changedBy(bolt.handle), near, delayTicks = LIGHTNING_SETTLE_TICKS)
    }

    companion {
        private val GROWN = Reason(ActionKind.BLOCK_CHANGE, CauseKind.GROWTH)

        private const val BUBBLE_DELAY_TICKS = 5L
        private const val LIGHTNING_REACH = 27
        private const val LIGHTNING_SETTLE_TICKS = 5L
        private const val BOLT_SEEN_TICKS = 100L
    }
}

private fun Material.comesOfCold(): Boolean = Tag.ICE.isTagged(this) || Tag.SNOW.isTagged(this)

private fun Material.makesBubbles(): Boolean =
    Tag.ENABLES_BUBBLE_COLUMN_DRAG_DOWN.isTagged(this) || Tag.ENABLES_BUBBLE_COLUMN_PUSH_UP.isTagged(this)

private fun Material.isCoral(): Boolean =
    Tag.CORALS.isTagged(this) || Tag.WALL_CORALS.isTagged(this) || Tag.CORAL_BLOCKS.isTagged(this)
