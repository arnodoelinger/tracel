package com.tracel.platform.paper.listener.world.cell

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent
import com.tracel.annotations.Observes
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.platform.common.capture.AIR
import com.tracel.platform.common.capture.blame.DispenseCell
import com.tracel.platform.common.capture.blame.DragonEggCell
import com.tracel.platform.common.capture.blame.FireCell
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.around
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.paper.bukkit.bridge.block.spot
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.fluid.freezesWaterBeside
import com.tracel.platform.paper.cartridges.fluid.makesBubbles
import com.tracel.platform.paper.cartridges.fluid.waterBeside
import com.tracel.platform.paper.cartridges.hazard.isFireBlock
import com.tracel.platform.paper.listener.TracelListener
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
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
class NaturalChangeListener(capture: EventCapture) : TracelListener(capture) {
    private val fertilized = tickSet<BlockPos>(1)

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
        val by = if (event.newState.type.comesOfCold()) null else FluidCell.mixedBy(event.block.spot())?.let(HolderId::Player)
        shape.became(event.block, event.newState, causeOr(by, CauseKind.NATURAL), by)
    }

    @Observes
    fun onEntityForm(event: EntityBlockFormEvent) {
        val former = event.entity
        val who = if (former is Player) HolderId.Player(former.uniqueId) else HolderId.Entity(former.uniqueId)
        val cause = if (who is HolderId.Player) CauseKind.PLAYER_ACTION else CauseKind.ENTITY_ACTION
        shape.became(event.block, event.newState, cause, who)
        val below = event.block.getRelative(BlockFace.DOWN)
        if (below.blockData is Snowable) {
            shape.reread(
                action = ActionKind.BLOCK_CHANGE,
                cause = cause,
                causedBy = who,
                blocks = listOf(below)
            )
        }
    }

    @Observes
    fun onSpread(event: BlockSpreadEvent) {
        if (!event.newState.type.isFireBlock()) {
            if (event.block.isFertilized()) return
            shape.became(event.block, event.newState, CauseKind.GROWTH)
            return
        }
        val by = FireCell.at(event.source.toBlockPos())
        shape.edit(
            block = event.block,
            before = AIR,
            after = event.newState.toShape(),
            action = ActionKind.BLOCK_PLACE,
            cause = causeOr(by, FireCell.originAt(event.source.toBlockPos()) ?: CauseKind.FIRE),
            causedBy = by?.let(HolderId::Player),
        )
    }

    @Observes
    fun onGrow(event: BlockGrowEvent) {
        if (event is BlockFormEvent || event.block.isFertilized()) return
        shape.became(event.block, event.newState, CauseKind.GROWTH)
    }

    @Observes
    fun onStructureGrow(event: StructureGrowEvent) {
        if (event.player != null) return
        if (event.isFromBonemeal) return
        shape.edits(
            action = ActionKind.BLOCK_CHANGE,
            cause = CauseKind.GROWTH,
            causedBy = null,
            world = WorldId(event.world.uid),
            edits = event.blocks.map { BlockEdit(it.toBlockPos(), it.block.toShape(), it.toShape()) },
        )
    }

    @Observes
    fun onFertilize(event: BlockFertilizeEvent) {
        val by = event.player?.let { HolderId.Player(it.uniqueId) }
        val shotBy = if (by == null) DispenseCell.at(event.block.toBlockPos()) else null
        shape.edits(
            action = ActionKind.BLOCK_GROW,
            cause = if (shotBy != null) CauseKind.DISPENSER else causeOr(by, CauseKind.GROWTH),
            causedBy = by ?: shotBy,
            world = WorldId(event.block.world.uid),
            edits = event.blocks.map { BlockEdit(it.toBlockPos(), it.block.toShape(), it.toShape()) },
        )
    }

    // The game first says it grew, then that somebody made it grow
    private fun Block.isFertilized(): Boolean = toBlockPos().let { at -> at in fertilized || at.around.any { it in fertilized } }

    @Observes
    fun onPortalCreate(event: PortalCreateEvent) {
        val by = (event.entity as? Player)?.let { HolderId.Player(it.uniqueId) }
        shape.reread(
            action = ActionKind.BLOCK_PLACE,
            cause = causeOr(by, CauseKind.NATURAL),
            causedBy = by,
            blocks = event.blocks.map { it.block },
        )
    }

    @Observes
    fun onFromTo(event: BlockFromToEvent) {
        val egg = event.block.type == Material.DRAGON_EGG
        val by = if (egg) DragonEggCell.lastAt(event.block.toBlockPos())
        else FluidCell.flowed(event.block.spot(), event.toBlock.toBlockPos())
        val cause = causeOr(by, CauseKind.FLUID)
        val causedBy = by?.let { HolderId.Player(it) }
        if (egg) shape.reread(ActionKind.BLOCK_CHANGE, cause, causedBy, listOf(event.block, event.toBlock))
        else shape.flowed(event.toBlock, cause, causedBy)
    }

    @Observes
    fun onFluidLevel(event: FluidLevelChangeEvent) {
        val by = FluidCell.levelChanged(event.block.spot())
        shape.flowed(
            event.block,
            causeOr(by, CauseKind.FLUID),
            by?.let { HolderId.Player(it) },
        )
    }

    @Observes
    fun onMoisture(event: MoistureChangeEvent) = shape.became(event.block, event.newState)

    // No event reports these: the world writes them straight in. Read them after instead

    @Observes
    @Suppress("DEPRECATION")
    fun onPlaceUnderWater(event: BlockPlaceEvent) {
        val block = event.blockPlaced
        if (block.type == Material.WET_SPONGE && block.world.isUltraWarm) {
            shape.reread(
                ActionKind.BLOCK_CHANGE,
                CauseKind.PLAYER_ACTION,
                HolderId.Player(event.player.uniqueId),
                listOf(block)
            )
        }
        if (block.type.makesBubbles() || event.blockReplacedState.type.makesBubbles()) {
            bubbleColumn(block, HolderId.Player(event.player.uniqueId))
        }
        if (block.type.freezesWaterBeside()) {
            shape.reread(
                ActionKind.BLOCK_CHANGE,
                CauseKind.PLAYER_ACTION,
                HolderId.Player(event.player.uniqueId),
                block.waterBeside(),
            ) { it.before != it.after }
        }
    }

    @Observes
    fun onBreakUnderWater(event: BlockBreakEvent) {
        if (event.block.type.makesBubbles()) bubbleColumn(event.block, HolderId.Player(event.player.uniqueId))
    }

    private fun bubbleColumn(base: Block, by: HolderId) {
        val column = ArrayList<Block>()
        var cell = base.getRelative(BlockFace.UP)
        while (cell.y < base.world.maxHeight && (cell.type == Material.WATER || cell.type == Material.BUBBLE_COLUMN)) {
            column += cell
            cell = cell.getRelative(BlockFace.UP)
        }
        if (column.isNotEmpty()) shape.reread(
            ActionKind.BLOCK_CHANGE,
            CauseKind.PLAYER_ACTION,
            by,
            column,
            delayTicks = BUBBLE_DELAY_TICKS
        )
    }

    @Observes
    fun onLightning(event: LightningStrikeEvent) = struck(event.lightning)

    @Observes
    fun onLightningSpawn(event: EntityAddToWorldEvent) {
        (event.entity as? LightningStrike)?.let(::struck)
    }

    private val seenBolts = tickSet<UUID>(BOLT_SEEN_TICKS)

    private fun struck(bolt: LightningStrike) {
        if (!seenBolts.add(bolt.uniqueId)) return
        val hit = bolt.location.block
        val near = ArrayList<Block>(LIGHTNING_REACH)
        for (dx in -1..1) for (dy in -2..0) for (dz in -1..1) near += hit.getRelative(dx, dy, dz)
        val summoner = bolt.causingPlayer?.uniqueId?.let(HolderId::Player)
        shape.reread(
            ActionKind.BLOCK_CHANGE,
            causeOr(summoner, CauseKind.LIGHTNING),
            summoner,
            near,
            delayTicks = LIGHTNING_SETTLE_TICKS
        ) { it.before != it.after }
    }

    companion {
        private const val BUBBLE_DELAY_TICKS = 5L
        private const val LIGHTNING_REACH = 27
        private const val LIGHTNING_SETTLE_TICKS = 5L
        private const val BOLT_SEEN_TICKS = 100L
    }
}

private fun Material.comesOfCold(): Boolean = Tag.ICE.isTagged(this) || Tag.SNOW.isTagged(this)
