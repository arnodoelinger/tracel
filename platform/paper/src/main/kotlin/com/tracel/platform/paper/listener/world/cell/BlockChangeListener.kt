package com.tracel.platform.paper.listener.world.cell

import com.destroystokyo.paper.event.block.BlockDestroyEvent
import com.tracel.annotations.Observes
import com.tracel.engine.capture.Deed
import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.engine.model.world.BlockPos
import com.tracel.engine.model.world.WorldId
import com.tracel.engine.model.world.block.BlockDataKey
import com.tracel.engine.model.world.block.BlockEdit
import com.tracel.engine.model.world.block.BlockShape
import com.tracel.platform.common.capture.blame.CrackCell
import com.tracel.platform.common.capture.blame.FireCell
import com.tracel.platform.common.capture.blame.Fluid
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.RedstoneTrigger
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.blame.causeBy
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.common.capture.isAirLike
import com.tracel.platform.common.capture.material.drop.released
import com.tracel.platform.common.tick.tickMap
import com.tracel.platform.common.tick.tickSet
import com.tracel.platform.common.util.geometry.structuralPartnerOf
import com.tracel.platform.paper.bukkit.bridge.block.BlockDataCache
import com.tracel.platform.paper.bukkit.bridge.block.spot
import com.tracel.platform.paper.bukkit.bridge.block.toBlockPos
import com.tracel.platform.paper.bukkit.bridge.block.toHolderId
import com.tracel.platform.paper.bukkit.bridge.block.toShape
import com.tracel.platform.paper.bukkit.bridge.entity.explosionActor
import com.tracel.platform.paper.capture.EventCapture
import com.tracel.platform.paper.cartridges.fluid.fluidOf
import com.tracel.platform.paper.cartridges.fluid.holdsFreeFluid
import com.tracel.platform.paper.cartridges.fluid.isWaterPlant
import com.tracel.platform.paper.cartridges.hazard.isFireBlock
import com.tracel.platform.paper.cartridges.item.isBucket
import com.tracel.platform.paper.cartridges.mechanics.fallsOff
import com.tracel.platform.paper.cartridges.mechanics.isShapedByNeighbours
import com.tracel.platform.paper.cartridges.nature.isMeltingIcicle
import com.tracel.platform.paper.listener.TracelListener
import com.tracel.platform.paper.listener.support.cell.*
import com.tracel.platform.paper.listener.support.recentExplosionNear
import io.papermc.paper.event.block.BlockBreakBlockEvent
import io.papermc.paper.event.block.VaultChangeStateEvent
import org.bukkit.Material
import org.bukkit.Tag
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.data.Directional
import org.bukkit.block.data.Waterlogged
import org.bukkit.block.data.type.Chest
import org.bukkit.block.data.type.RedstoneWire
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.LightningStrike
import org.bukkit.entity.Player
import org.bukkit.entity.Projectile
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
class BlockChangeListener(
    capture: EventCapture,
    private val redstoneTriggers: RedstoneTrigger,
) : TracelListener(capture) {
    private val trampled = tickMap<BlockPos, HolderId>(1)
    private val destroyed = tickSet<BlockPos>(2)

    @Observes
    fun onPlace(event: BlockPlaceEvent) {
        if (event is BlockMultiPlaceEvent) return
        val player = HolderId.Player(event.player.uniqueId)
        shape.edit(
            block = event.block,
            before = event.blockReplacedState.toShape(),
            after = event.block.toShape(),
            action = ActionKind.BLOCK_PLACE,
            cause = CauseKind.PLAYER_ACTION,
            causedBy = player,
        )
        rememberActor(event.player.uniqueId, event.block)
        TouchCell.remember(event.player.uniqueId, event.block.spot())
        rereadNeighbours(event.block, player)
    }

    private fun Block.around(): List<Block> = BlockFace.entries.filter { it.isCartesian }.map(::getRelative)

    private fun rereadNeighbours(block: Block, by: HolderId) {
        val around = block.around().filter { it.isShapedByNeighbours() }
        if (around.isEmpty()) return
        shape.reread(
            action = ActionKind.BLOCK_CHANGE,
            cause = CauseKind.PLAYER_ACTION,
            causedBy = by,
            blocks = around
        ) { it.before != it.after && !it.after.isAirLike && !it.isOnlyCharged() }
    }

    // Redstone dust, rails and repeaters go without an event
    private fun rereadUnsupported(block: Block, by: HolderId) = shape.reread(
        action = ActionKind.BLOCK_BREAK,
        cause = CauseKind.PLAYER_ACTION,
        causedBy = by,
        blocks = block.around().filter { !it.type.isAir },
    ) { it.after.isAirLike && !it.before.isAirLike && it.at !in destroyed && it.before.fallsOff(block.world, it.at) }

    @Observes
    fun onMultiPlace(event: BlockMultiPlaceEvent) {
        shape.edits(
            action = ActionKind.BLOCK_PLACE,
            cause = CauseKind.PLAYER_ACTION,
            causedBy = HolderId.Player(event.player.uniqueId),
            world = WorldId(event.block.world.uid),
            edits = event.replacedBlockStates.map { replaced ->
                val block = replaced.block
                BlockEdit(block.toBlockPos(), replaced.toShape(), block.toShape())
            },
        )
    }

    @Observes
    fun onBreak(event: BlockBreakEvent) {
        val player = HolderId.Player(event.player.uniqueId)
        if (event.block.leavesWater()) {
            shape.reread(
                action = ActionKind.BLOCK_BREAK,
                cause = CauseKind.PLAYER_ACTION,
                causedBy = player,
                blocks = listOf(event.block)
            )
        } else {
            shape.removed(
                block = event.block,
                cause = CauseKind.PLAYER_ACTION,
                causedBy = player
            )
        }
        rememberActor(event.player.uniqueId, event.block)
        event.block.otherHalf()?.let { half ->
            shape.reread(
                // The other half of a chest stays, as a chest of its own
                action = if (half.blockData is Chest) ActionKind.BLOCK_CHANGE else ActionKind.BLOCK_BREAK,
                cause = CauseKind.PLAYER_ACTION,
                causedBy = player,
                blocks = listOf(half),
            ) { it.before != it.after }
        }
        rereadNeighbours(event.block, player)
        rereadUnsupported(event.block, player)
        val falling = gravityAbove(event.block)
        if (falling.isNotEmpty()) {
            shape.reread(
                action = ActionKind.BLOCK_CHANGE,
                cause = CauseKind.PLAYER_ACTION,
                causedBy = player,
                blocks = falling
            )
        }
    }

    @Observes
    fun onBurn(event: BlockBurnEvent) {
        val by = FireCell.at(event.ignitingBlock?.toBlockPos()) ?: FireCell.at(event.block.toBlockPos())
        by?.let {
            FireCell.lit(event.block.toBlockPos(), it)
            TouchCell.remember(it, event.block.spot())
        }
        val natural = FireCell.originAt(event.ignitingBlock?.toBlockPos()) ?: FireCell.originAt(event.block.toBlockPos()) ?: CauseKind.FIRE
        if (by == null) FireCell.litBy(event.block.toBlockPos(), natural)
        shape.removed(
            block = event.block,
            cause = causeOr(by, natural),
            causedBy = by?.let(HolderId::Player)
        )
    }

    @Observes(ignoreCancelled = false)
    fun onBreakBlock(event: BlockBreakBlockEvent) {
        val by = FluidCell.ownerOf(event.source.spot()) ?: FluidCell.ownerOf(event.block.spot())
        shape.removed(
            block = event.block,
            cause = causeOr(by, CauseKind.NATURAL),
            causedBy = by?.let(HolderId::Player)
        )
    }

    @Observes
    fun onDestroy(event: BlockDestroyEvent) {
        destroyed.add(event.block.toBlockPos())
        if (ChangeEcho.repeats(event.block, event.newState)) return
        val by = if (event.block.isMeltingIcicle()) null
        else TouchCell.causeOf(event.block.spot()) ?: event.block.wetPlayer()
        // The wheat on a trampled field goes with whoever trampled it
        val who = by?.let(HolderId::Player) ?: trampled[event.block.getRelative(BlockFace.DOWN).toBlockPos()]
        shape.edit(
            block = event.block,
            before = event.block.toShape(),
            after = BlockShape(BlockDataKey(event.newState.asString)),
            action = ActionKind.BLOCK_BREAK,
            cause = causeBy(who),
            causedBy = who,
        )
    }

    @Observes
    fun onDispenseBucket(event: BlockDispenseEvent) {
        val type = event.item.type
        if (!type.isBucket()) return
        val facing = (event.block.blockData as? Directional)?.facing ?: return
        val target = event.block.getRelative(facing)
        val block = event.block
        val by = redstoneTriggers.recentPressNear(block.toBlockPos())
            ?: block.toHolderId()
        shape.reread(
            action = ActionKind.BLOCK_CHANGE,
            cause = CauseKind.DISPENSER,
            causedBy = by,
            blocks = listOf(target)
        )
    }

    @Observes
    fun onVaultState(event: VaultChangeStateEvent) {
        afterTick(
            block = event.block,
            action = ActionKind.BLOCK_CHANGE,
            player = event.player?.uniqueId
        )
    }

    @Observes
    fun onEntityEnterBlock(event: EntityEnterBlockEvent) {
        shape.reread(
            action = ActionKind.BLOCK_CHANGE,
            cause = CauseKind.ENTITY_ACTION,
            causedBy = HolderId.Entity(event.entity.uniqueId),
            blocks = listOf(event.block),
        )
    }

    @Observes
    fun onIgnite(event: BlockIgniteEvent) {
        val igniter = event.ignitingEntity
        val shooter = ((igniter as? Projectile)?.shooter as? Player)?.uniqueId
        val summoner = (igniter as? LightningStrike)?.causingPlayer?.uniqueId
        val player = event.player?.uniqueId ?: shooter ?: summoner
        val explosion = when (event.cause) {
            BlockIgniteEvent.IgniteCause.FIREBALL,
            BlockIgniteEvent.IgniteCause.EXPLOSION,
            BlockIgniteEvent.IgniteCause.ENDER_CRYSTAL,
                -> true

            else -> false
        }
        val natural = when (event.cause) {
            BlockIgniteEvent.IgniteCause.LIGHTNING -> CauseKind.LIGHTNING
            BlockIgniteEvent.IgniteCause.LAVA -> CauseKind.FIRE
            BlockIgniteEvent.IgniteCause.SPREAD -> FireCell.originAt(event.ignitingBlock?.toBlockPos()) ?: CauseKind.FIRE
            else -> CauseKind.NATURAL
        }
        val carried = event.cause == BlockIgniteEvent.IgniteCause.SPREAD || event.cause == BlockIgniteEvent.IgniteCause.LAVA
        val cause = when {
            explosion -> CauseKind.EXPLOSION
            shooter != null -> CauseKind.PROJECTILE
            player != null -> CauseKind.PLAYER_ACTION
            carried && FireCell.at(event.ignitingBlock?.toBlockPos()) != null -> CauseKind.PLAYER_ACTION
            carried && event.ignitingBlock?.let { FluidCell.ownerOf(it.spot()) } != null -> CauseKind.PLAYER_ACTION
            else -> natural
        }
        if (cause != CauseKind.NATURAL && cause in CauseKind.naturalCauses) FireCell.litBy(event.block.toBlockPos(), cause)
        val lighter = player
            ?: (igniter as? Player)?.uniqueId
            ?: FireCell.at(event.ignitingBlock?.toBlockPos()).takeIf { event.cause == BlockIgniteEvent.IgniteCause.SPREAD }
            ?: event.ignitingBlock?.let { FluidCell.ownerOf(it.spot()) }
                .takeIf { event.cause == BlockIgniteEvent.IgniteCause.LAVA }
        val by = player?.let(HolderId::Player)
            ?: igniter?.let { redstoneTriggers.explosionActor(it) }
            ?: lighter?.let(HolderId::Player)
            ?: if (explosion) redstoneTriggers.recentExplosionNear(event.block.location) else null
        (by as? HolderId.Player)?.let { FireCell.lit(event.block.toBlockPos(), it.uuid) }

        // The spread that follows is logged on its own
        if (event.cause == BlockIgniteEvent.IgniteCause.SPREAD && event.ignitingBlock?.type?.isFireBlock() == true) return

        // Neighbor air -> fire at a lower seq than the break restored to air; delay
        if (explosion) {
            shape.reread(
                action = ActionKind.BLOCK_PLACE,
                cause = cause,
                causedBy = by,
                blocks = listOf(event.block),
                delayTicks = 2L,
            )
            return
        }
        val around = ArrayList<Block>(7)
        around += event.block
        for (face in BlockFace.entries) {
            if (!face.isCartesian) continue
            around += event.block.getRelative(face)
        }
        shape.reread(
            action = ActionKind.BLOCK_PLACE,
            cause = cause,
            causedBy = by,
            blocks = around
        )
    }

    @Observes
    fun onProjectileHit(event: ProjectileHitEvent) {
        val player = (event.entity.shooter as? Player) ?: return
        event.hitBlock?.let { TouchCell.remember(player.uniqueId, it.spot()) }
    }

    @Observes
    fun onSpongeAbsorb(event: SpongeAbsorbEvent) {
        val touched = (event.blocks.map { it.block } + event.block).distinct()
        val by = TouchCell.sameTick(event.block.spot())?.let(HolderId::Player)
        val cause = causeOr(by, CauseKind.NATURAL)
        shape.reread(
            action = ActionKind.BLOCK_CHANGE,
            cause = cause,
            causedBy = by,
            blocks = touched
        )
        val plants = touched.filter { it.isWaterPlant() }
        if (plants.isNotEmpty()) {
            material.releasing(
                deed = Deed(cause, by, event.block.toBlockPos()),
                releases = plants.map { it.toBlockPos().released },
            )
        }
    }

    @Observes
    fun onFade(event: BlockFadeEvent) {
        if (ChangeEcho.repeats(event.block, event.newState.blockData)) return
        // Brittle ice breaking is a fade and then a destroy of the same block
        if (event.newState.type.isAir) ChangeEcho.logged(event.block, event.newState.blockData)
        val cracker = CrackCell.behind(event.block.spot())
        if (cracker != null) {
            shape.became(
                block = event.block,
                newState = event.newState,
                cause = causeBy(cracker),
                causedBy = cracker,
            )
            return
        }
        val by = if (event.block.type.isCoral()) FluidCell.driedBy(event.block.spot()) else null
        shape.became(
            block = event.block,
            newState = event.newState,
            cause = causeOr(by, CauseKind.NATURAL),
            causedBy = by?.let { HolderId.Player(it) },
        )
    }

    @Observes
    fun onLeavesDecay(event: LeavesDecayEvent) = shape.removed(event.block)

    @Observes
    fun onEntityChangeBlock(event: EntityChangeBlockEvent) {
        val entity = event.entity
        val falling = entity is FallingBlock
        // A falling block changes two cells: the one it leaves, still its own block, then the one it lands in
        val leaving = entity is FallingBlock && event.block.type == entity.blockData.material
        val shooter = ((entity as? Projectile)?.shooter as? Player)?.uniqueId
        val by = (entity as? Player)?.uniqueId ?: shooter ?: when {
            leaving -> TouchCell.causeOf(event.block.spot())?.also { TouchCell.dropped(entity.uniqueId, it) }
            falling -> TouchCell.dropperOf(entity.uniqueId).also { TouchCell.landed(entity.uniqueId) }
            else -> null
        }
        val cause = if (shooter != null) CauseKind.PROJECTILE
        else causeOr(by, if (falling) CauseKind.NATURAL else CauseKind.ENTITY_ACTION)
        val causedBy = by?.let { HolderId.Player(it) } ?: if (falling) null else HolderId.Entity(entity.uniqueId)
        causedBy?.let { CrackCell.cracked(event.block.spot(), it) }
        ChangeEcho.logged(event.block, event.blockData)
        shape.edit(
            block = event.block,
            before = event.block.toShape(),
            after = BlockShape(BlockDataKey(event.blockData.asString)),
            action = ActionKind.BLOCK_CHANGE,
            cause = cause,
            causedBy = causedBy,
        )
        if (event.block.type == Material.FARMLAND && causedBy != null) trampled.put(event.block.toBlockPos(), causedBy)
    }

    @Observes
    fun onBucketEmpty(event: PlayerBucketEmptyEvent) {
        val fluid = when (event.bucket) {
            Material.LAVA_BUCKET -> Fluid.LAVA
            Material.POWDER_SNOW_BUCKET -> null
            else -> Fluid.WATER
        }
        if (fluid == null) FluidCell.stirred(event.player.uniqueId, event.block.spot())
        else FluidCell.poured(event.player.uniqueId, event.block.spot(), fluid)
        afterTick(event.block, ActionKind.BLOCK_CHANGE, event.player.uniqueId)
    }

    @Observes
    fun onBucketFill(event: PlayerBucketFillEvent) {
        FluidCell.taken(event.player.uniqueId, event.block.spot())
        afterTick(event.block, ActionKind.BLOCK_CHANGE, event.player.uniqueId)
    }

    @Observes
    fun onSignChange(event: SignChangeEvent) = afterTick(event.block, ActionKind.SIGN_EDIT, event.player.uniqueId)

    private fun afterTick(block: Block, action: ActionKind, player: UUID?) =
        shape.reread(
            action,
            causeOr(player, CauseKind.NATURAL),
            player?.let(HolderId::Player),
            listOf(block),
        )
}

private fun Block.leavesWater(): Boolean =
    type == Material.ICE || (blockData as? Waterlogged)?.isWaterlogged == true

private fun Block.wetPlayer(): UUID? = if (holdsFreeFluid()) FluidCell.ownerOf(this.spot()) else null

private fun Material.isCoral(): Boolean =
    Tag.CORALS.isTagged(this) || Tag.WALL_CORALS.isTagged(this) || Tag.CORAL_BLOCKS.isTagged(this)

private fun rememberActor(player: UUID, block: Block) {
    TouchCell.remember(player, block.spot())
    val left = if (block.type == Material.ICE) Fluid.WATER else fluidOf(block)
    if (left != null) FluidCell.poured(player, block.spot(), left) else FluidCell.stirred(player, block.spot())
}

// The same dust that only carries another signal
private fun BlockEdit.isOnlyCharged(): Boolean {
    val was = BlockDataCache.of(before.data) as? RedstoneWire ?: return false
    val now = BlockDataCache.of(after.data) as? RedstoneWire ?: return false
    return was.clone().let { (it as RedstoneWire).power = now.power; it == now }
}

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
