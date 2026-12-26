package com.tracel.platform.fabric.capture.block

import com.tracel.engine.model.cause.CauseKind
import com.tracel.engine.model.holder.HolderId
import com.tracel.engine.model.world.ActionKind
import com.tracel.platform.common.capture.blame.CrackCell
import com.tracel.platform.common.capture.blame.FireCell
import com.tracel.platform.common.capture.blame.FluidCell
import com.tracel.platform.common.capture.blame.TouchCell
import com.tracel.platform.common.capture.blame.causeBy
import com.tracel.platform.common.capture.blame.causeOr
import com.tracel.platform.fabric.capture.Act
import com.tracel.platform.fabric.capture.Acting
import com.tracel.platform.fabric.server.cell
import net.minecraft.core.BlockPos
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LightningBolt
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.item.FallingBlockEntity
import net.minecraft.world.entity.projectile.Projectile
import net.minecraft.world.entity.projectile.hurtingprojectile.AbstractHurtingProjectile
import net.minecraft.world.item.BlockItem
import net.minecraft.world.level.block.*
import java.util.*

/**
 * Says why a block changed, going by what the game is busy with.
 */
internal object BlockBlame {
    // What is told is told for good, even that there is nothing to write
    private class Verdict(val reason: Reason?)

    private val SILENT = Verdict(null)

    /**
     * Why this [change] happened, or `null` if it is none of history's business.
     */
    fun reasonOf(change: BlockChange): Reason? {
        var direct = true
        var grown = false
        for (act in Acting.acts) {
            when (act) {
                Act.Answering -> direct = false
                Act.Growing -> grown = true
                else -> verdict(act, change, direct)?.let { found ->
                    val reason = found.reason ?: return null
                    return if (grown) reason.copy(action = ActionKind.BLOCK_GROW) else reason
                }
            }
        }
        return unseen(change, direct)
    }

    private fun verdict(act: Act, change: BlockChange, direct: Boolean): Verdict? = when (act) {
        Act.Settling -> SILENT
        is Act.Breaking -> broken(act, change, direct)
        is Act.Using -> used(act, change, direct)
        is Act.Touching -> if (direct || !change.sameBlock) byPlayer(act.player, ActionKind.BLOCK_CHANGE) else SILENT
        is Act.Living -> lived(act.entity, change, direct)
        is Act.Command -> if (direct || !change.sameBlock) told(ActionKind.BLOCK_CHANGE, act.run.cause, act.run.who) else SILENT
        is Act.BlockTurn -> turned(act, change, direct)
        is Act.FluidTurn -> flowed(act, change)
        is Act.Blast -> blasted(act, change)
        is Act.Piston -> told(ActionKind.BLOCK_CHANGE, if (act.by is HolderId.Player) CauseKind.PLAYER_ACTION else CauseKind.NATURAL, act.by)
        is Act.Dispensing -> if (direct || !change.sameBlock) told(ActionKind.BLOCK_CHANGE, CauseKind.DISPENSER, act.by) else SILENT
        is Act.Destroying -> if (act.at == change.at && !torn()) destroyed(change) else null
        Act.TileTurn -> when {
            change.sameBlock -> if (change.after.block is VaultBlock) told(ActionKind.BLOCK_CHANGE, CauseKind.NATURAL) else SILENT
            change.after.block is SculkBehaviour -> told(ActionKind.BLOCK_CHANGE, CauseKind.GROWTH)
            else -> null
        }
        Act.Weather -> told(ActionKind.BLOCK_CHANGE, CauseKind.NATURAL)
        Act.Loosening -> loosened(change)
        Act.Opening -> of(ActionKind.BLOCK_PLACE, Acting.player?.uuid, CauseKind.NATURAL)
        Act.Answering, Act.Drinking, Act.Growing, is Act.Turning -> null
    }

    private fun broken(act: Act.Breaking, change: BlockChange, direct: Boolean): Verdict = when {
        change.lit -> byPlayer(act.player, ActionKind.BLOCK_PLACE)
        !direct && change.sameBlock -> beside(change) { byPlayer(act.player, ActionKind.BLOCK_CHANGE) }
        change.gone -> byPlayer(act.player, ActionKind.BLOCK_BREAK)
        else -> byPlayer(act.player, ActionKind.BLOCK_CHANGE)
    }

    private fun used(act: Act.Using, change: BlockChange, direct: Boolean): Verdict {
        val item = act.item
        val placed = item is BlockItem && !change.gone &&
                (change.after.block === item.block || direct && !change.sameBlock && change.before.canBeReplaced())
        return when {
            change.lit -> byPlayer(act.player, ActionKind.BLOCK_PLACE)
            placed && direct -> byPlayer(act.player, ActionKind.BLOCK_PLACE)
            change.hardened && item !is BlockItem -> hardened(change)
            // The bed or the anchor goes first, then the blast
            direct && change.gone && act.state?.blastsWhenUsed == true && change.before.block === act.state.block ->
                told(ActionKind.BLOCK_BREAK, CauseKind.EXPLOSION, HolderId.Player(act.player.uuid))
            !direct && change.sameBlock -> when {
                change.before.block is DoorBlock && act.state?.block === change.before.block && act.at?.isBesideDoor(change) == true ->
                    byPlayer(act.player, ActionKind.BLOCK_CHANGE)
                else -> beside(change) { byPlayer(act.player, ActionKind.BLOCK_CHANGE) }
            }
            else -> byPlayer(act.player, ActionKind.BLOCK_CHANGE)
        }
    }

    private fun BlockPos.isBesideDoor(change: BlockChange) = above() == change.at || below() == change.at

    // Redstone and leaves answer from afar, that is not worth a word
    private inline fun beside(change: BlockChange, by: () -> Verdict): Verdict =
        if (change.before.shapedByNeighbours && !change.before.onlyCharged(change.after)) by() else SILENT

    private fun lived(entity: Entity, change: BlockChange, direct: Boolean): Verdict? {
        if (change.sameBlock && (!direct || change.before.onlyStirred(change.after))) return SILENT
        return when (entity) {
            is ServerPlayer -> byPlayer(entity, ActionKind.BLOCK_CHANGE)
            is FallingBlockEntity -> of(
                action = ActionKind.BLOCK_CHANGE,
                player = TouchCell.dropperOf(entity.uuid).also { TouchCell.landed(entity.uuid) },
                otherwise = CauseKind.NATURAL,
            )
            is LightningBolt -> of(
                action = if (change.lit) ActionKind.BLOCK_PLACE else ActionKind.BLOCK_CHANGE,
                player = entity.cause?.uuid,
                otherwise = CauseKind.LIGHTNING,
            )
            is Projectile -> shot(entity, change)
            is LivingEntity -> told(ActionKind.BLOCK_CHANGE, CauseKind.ENTITY_ACTION, HolderId.Entity(entity.uuid))
            // Boats, carts and dropped items do little by themselves
            else -> if (change.sameBlock) SILENT
            else told(ActionKind.BLOCK_CHANGE, CauseKind.ENTITY_ACTION, HolderId.Entity(entity.uuid))
        }
    }

    private fun shot(projectile: Projectile, change: BlockChange): Verdict {
        val owner = projectile.owner
        val by = when (owner) {
            null -> HolderId.Entity(projectile.uuid)
            is ServerPlayer -> HolderId.Player(owner.uuid)
            else -> HolderId.Entity(owner.uuid)
        }
        if (change.lit && projectile is AbstractHurtingProjectile) return told(ActionKind.BLOCK_PLACE, CauseKind.EXPLOSION, by)
        return told(
            action = if (change.lit) ActionKind.BLOCK_PLACE else ActionKind.BLOCK_CHANGE,
            cause = if (by is HolderId.Player) CauseKind.PROJECTILE else CauseKind.ENTITY_ACTION,
            by = by,
        )
    }

    private fun turned(act: Act.BlockTurn, change: BlockChange, direct: Boolean): Verdict? {
        val own = act.at == change.at
        val turning = act.state.block
        return when {
            turning is BaseFireBlock -> burned(act, change)
            change.hardened && !own -> hardened(change)
            change.before.cracksUnderfoot -> cracked(change)
            change.sameBlock -> when {
                change.before.grewInto(change.after) -> told(ActionKind.BLOCK_CHANGE, CauseKind.GROWTH)
                own && turning is FarmlandBlock -> told(ActionKind.BLOCK_CHANGE, CauseKind.NATURAL)
                else -> SILENT
            }
            turning is SpongeBlock -> null
            own && turning is LeavesBlock && change.gone -> told(ActionKind.BLOCK_BREAK, CauseKind.NATURAL)
            own && (turning is CoralBlock || turning is BaseCoralPlantTypeBlock) ->
                of(ActionKind.BLOCK_CHANGE, FluidCell.driedBy(change.spot), CauseKind.NATURAL)
            turning is BubbleColumnBlock || change.after.block is BubbleColumnBlock || change.before.block is BubbleColumnBlock ->
                of(ActionKind.BLOCK_CHANGE, TouchCell.lately(change.spot.at), CauseKind.NATURAL)
            // A sapling makes way for its own trunk
            own && turning !is VegetationBlock && turning !is BambooSaplingBlock || own && change.gone ->
                told(ActionKind.BLOCK_CHANGE, CauseKind.NATURAL)
            !direct || change.gone -> null
            else -> told(ActionKind.BLOCK_CHANGE, CauseKind.GROWTH)
        }
    }

    private fun cracked(change: BlockChange): Verdict {
        val by = CrackCell.behind(change.spot)
        return told(ActionKind.BLOCK_CHANGE, causeBy(by), by)
    }

    private fun burned(act: Act.BlockTurn, change: BlockChange): Verdict {
        if (change.sameBlock) return SILENT
        if (act.at == change.at) return told(ActionKind.BLOCK_CHANGE, CauseKind.NATURAL)
        val source = change.level.cell(act.at)
        val by = FireCell.at(source) ?: FireCell.at(change.spot.at)
        val natural = FireCell.originAt(source) ?: FireCell.originAt(change.spot.at) ?: CauseKind.FIRE
        if (by == null) FireCell.litBy(change.spot.at, natural)
        else {
            FireCell.lit(change.spot.at, by)
            if (!change.before.isAir) TouchCell.remember(by, change.spot)
        }
        return of(if (change.lit && change.before.isAir) ActionKind.BLOCK_PLACE else ActionKind.BLOCK_BREAK, by, natural)
    }

    private fun flowed(act: Act.FluidTurn, change: BlockChange): Verdict {
        if (change.hardened) return hardened(change)
        val source = BlockSpot(change.level, act.at)
        if (change.lit) {
            val by = FluidCell.ownerOf(source)
            if (by == null) FireCell.litBy(change.spot.at, CauseKind.FIRE) else FireCell.lit(change.spot.at, by)
            return of(ActionKind.BLOCK_PLACE, by, CauseKind.FIRE)
        }
        val by = if (act.at == change.at) FluidCell.levelChanged(change.spot) else FluidCell.flowed(source, change.spot.at)
        return of(ActionKind.BLOCK_CHANGE, by, CauseKind.FLUID)
    }

    private fun hardened(change: BlockChange): Verdict =
        of(ActionKind.BLOCK_CHANGE, FluidCell.mixedBy(change.spot), CauseKind.NATURAL)

    private fun blasted(act: Act.Blast, change: BlockChange): Verdict = when {
        act.harmless -> SILENT
        change.lit -> {
            (act.by as? HolderId.Player)?.let { FireCell.lit(change.spot.at, it.uuid) }
                ?: FireCell.litBy(change.spot.at, CauseKind.EXPLOSION)
            Verdict(Reason(ActionKind.BLOCK_PLACE, CauseKind.EXPLOSION, act.by))
        }
        change.sameBlock -> beside(change) { Verdict(Reason(ActionKind.BLOCK_CHANGE, CauseKind.EXPLOSION, act.by, act.millis)) }
        else -> Verdict(Reason(if (change.gone) ActionKind.BLOCK_BREAK else ActionKind.BLOCK_CHANGE, CauseKind.EXPLOSION, act.by, act.millis))
    }

    private fun loosened(change: BlockChange): Verdict =
        of(ActionKind.BLOCK_CHANGE, TouchCell.causeOf(change.spot), CauseKind.NATURAL)

    // By a hand, a command or a mob, not by the world
    private fun torn(): Boolean = when (val by = Acting.acts.dropWhile { it is Act.Destroying }.firstOrNull()) {
        is Act.Breaking, is Act.Command -> true
        is Act.Living -> by.entity is LivingEntity || by.entity is Projectile
        else -> false
    }

    private fun destroyed(change: BlockChange): Verdict {
        if (change.before.cracksUnderfoot) return cracked(change)
        val washing = Acting.acts.firstNotNullOfOrNull { it as? Act.FluidTurn }
        val by = when {
            washing != null -> FluidCell.ownerOf(BlockSpot(change.level, washing.at)) ?: FluidCell.ownerOf(change.spot)
            change.before.melts(change.level, change.at) -> null
            else -> TouchCell.causeOf(change.spot) ?: change.spot.takeIf { it.fluid != null }?.let(FluidCell::ownerOf)
        }
        if (by != null) return byPlayer(by, ActionKind.BLOCK_BREAK)
        // The wheat on a trampled field goes with whoever trampled it
        return when (val treader = Acting.acts.firstNotNullOfOrNull { (it as? Act.Living)?.entity as? LivingEntity }) {
            null -> told(ActionKind.BLOCK_BREAK, CauseKind.NATURAL)
            is ServerPlayer -> byPlayer(treader, ActionKind.BLOCK_BREAK)
            else -> told(ActionKind.BLOCK_BREAK, CauseKind.ENTITY_ACTION, HolderId.Entity(treader.uuid))
        }
    }

    private fun unseen(change: BlockChange, direct: Boolean): Reason? {
        if (change.sameBlock || change.before.restless && change.after.restless) return null
        if (change.hardened) return hardened(change).reason
        val action = when {
            change.after.isAir -> ActionKind.BLOCK_BREAK
            change.before.isAir -> ActionKind.BLOCK_PLACE
            else -> ActionKind.BLOCK_CHANGE
        }
        val by = if (direct) null else TouchCell.lately(change.spot.at)
        return Reason(action, causeOr(by, CauseKind.UNSEEN), by?.let(HolderId::Player))
    }

    private fun byPlayer(player: ServerPlayer, action: ActionKind) = byPlayer(player.uuid, action)

    private fun byPlayer(player: UUID, action: ActionKind) = told(action, CauseKind.PLAYER_ACTION, HolderId.Player(player))

    private fun of(action: ActionKind, player: UUID?, otherwise: CauseKind) =
        told(action, causeOr(player, otherwise), player?.let(HolderId::Player))

    private fun told(action: ActionKind, cause: CauseKind, by: HolderId? = null) = Verdict(Reason(action, cause, by))
}
